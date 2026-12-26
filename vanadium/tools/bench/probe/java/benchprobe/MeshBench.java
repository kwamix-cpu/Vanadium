package benchprobe;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexSorting;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.CRC32C;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SectionBufferBuilderPack;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.renderer.block.BlockModelLighter;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.FluidRenderer;
import net.minecraft.client.renderer.block.FluidStateModelSet;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * Times section meshing alone, on one thread, over the same real sections every pass. The checksum
 * covers every vertex byte, so two runs with the same checksum built identical geometry and light.
 */
final class MeshBench {
	private MeshBench() {}

	private record Job(SectionPos pos, RenderSectionRegion region) {}

	private static final int RADIUS = Integer.getInteger("vanadium.bench.meshRadius", 5);

	/** Every chunk that will be read, neighbours included, has to be loaded, so all runs mesh the same blocks. */
	static boolean ready(Minecraft mc) {
		SectionPos center = SectionPos.of(mc.player);
		for (int cx = -RADIUS - 1; cx <= RADIUS + 1; cx++) for (int cz = -RADIUS - 1; cz <= RADIUS + 1; cz++) {
			if (!mc.level.getChunkSource().hasChunk(center.x() + cx, center.z() + cz)) return false;
		}
		return true;
	}

	static void run(Minecraft mc, Path out, String label, boolean jfr) {
		try {
			SectionCompiler compiler = (SectionCompiler) find(find(mc.levelRenderer, "SectionRenderDispatcher"), "SectionCompiler");
			List<Job> jobs = new ArrayList<>();
			SectionPos center = SectionPos.of(mc.player);
			RenderRegionCache cache = new RenderRegionCache();
			for (int cx = -RADIUS; cx <= RADIUS; cx++) for (int cz = -RADIUS; cz <= RADIUS; cz++) {
				LevelChunk chunk = mc.level.getChunk(center.x() + cx, center.z() + cz);
				LevelChunkSection[] sections = chunk.getSections();
				for (int i = 0; i < sections.length; i++) {
					if (sections[i].hasOnlyAir()) continue;
					SectionPos pos = SectionPos.of(chunk.getPos().x(), chunk.getSectionYFromSectionIndex(i), chunk.getPos().z());
					jobs.add(new Job(pos, cache.createRegion(mc.level, pos.asLong())));
				}
			}
			StringBuilder report = new StringBuilder();
			Thread thread = new Thread(() -> {
				try (SectionBufferBuilderPack pack = new SectionBufferBuilderPack()) {
					if (Boolean.getBoolean("vanadium.bench.verify")) {
						System.out.println("[VERIFY] " + label + " " + verify(compiler, jobs, pack));
					}
					long checksum = pass(compiler, jobs, pack, true);
					long warmEnd = System.nanoTime() + 8_000_000_000L;
					while (System.nanoTime() < warmEnd) pass(compiler, jobs, pack, false);
					jdk.jfr.Recording recording = jfr ? new jdk.jfr.Recording() : null;
					if (jfr) {
						recording.enable("jdk.ExecutionSample").withPeriod(java.time.Duration.ofMillis(5));
						recording.start();
					}
					List<Double> micros = new ArrayList<>();
					long end = System.nanoTime() + 10_000_000_000L;
					while (System.nanoTime() < end || micros.size() < 5) {
						long start = System.nanoTime();
						pass(compiler, jobs, pack, false);
						micros.add((System.nanoTime() - start) / 1000.0 / jobs.size());
					}
					if (jfr) {
						recording.stop();
						recording.dump(out.resolve("mesh-" + label + ".jfr"));
						recording.close();
					}
					micros.sort(null);
					report.append(String.format(Locale.ROOT, "[MESH %s] sections=%d passes=%d median=%.2f us/section best=%.2f checksum=%08x",
						label, jobs.size(), micros.size(), micros.get(micros.size() / 2), micros.get(0), checksum));
				} catch (Throwable t) {
					report.append("[MESH ").append(label).append("] failed: ").append(t);
					t.printStackTrace();
				}
			}, "MeshBench");
			thread.start();
			thread.join();
			System.out.println(report);
			Files.writeString(out.resolve("mesh-" + label + ".txt"), report + "\n");
		} catch (Exception e) {
			throw new RuntimeException(e);
		}
	}

	private static long pass(SectionCompiler compiler, List<Job> jobs, SectionBufferBuilderPack pack, boolean checksum) {
		CRC32C crc = new CRC32C();
		for (Job job : jobs) {
			SectionCompiler.Results results = compiler.compile(job.pos, job.region, VertexSorting.byDistance(0f, 0f, 0f), pack);
			if (checksum) results.renderedLayers.forEach((layer, mesh) -> {
				crc.update(layer.ordinal());
				ByteBuffer vertices = mesh.vertexBuffer().duplicate();
				crc.update(vertices);
			});
			results.release();
			pack.discardAll();
		}
		return crc.getValue();
	}

	/**
	 * Builds every section twice: through the mod, and through a copy of the game's own compile loop that calls the
	 * game's own block renderer. Compares all vertex bytes. Region baking is off meanwhile, as it moves vertices.
	 */
	private static String verify(SectionCompiler compiler, List<Job> jobs, SectionBufferBuilderPack pack) throws Exception {
		String base = System.getProperty("vanadium.bench.package", "com.vanadium");
		String common = base.endsWith("vanadium") ? "VanadiumCommon" : "VanadiumCommon";
		Object config = Class.forName(base + "." + common).getMethod("config").invoke(null);
		boolean multi = set(config, "terrainMultiDraw", false), buckets = set(config, "terrainDirectionalFaceCulling", false);
		Field corrected = Class.forName(base + ".render.terrain.DirectBlockMesher").getField("correctedCorners");
		boolean was = corrected.getBoolean(null);
		corrected.setBoolean(null, false);
		int quads = 0, positions = 0, colors = 0, lights = 0, sections = 0, order = 0;
		String first = "";
		try (SectionBufferBuilderPack reference = new SectionBufferBuilderPack()) {
			for (Job job : jobs) {
				SectionCompiler.Results results = compiler.compile(job.pos, job.region, VertexSorting.byDistance(0f, 0f, 0f), pack);
				java.util.Map<ChunkSectionLayer, MeshData> expected = vanilla(compiler, job, reference);
				boolean same = results.renderedLayers.keySet().equals(expected.keySet());
				if (!same) order++;
				for (var entry : expected.entrySet()) {
					MeshData mine = results.renderedLayers.get(entry.getKey());
					if (mine == null) continue;
					ByteBuffer a = entry.getValue().vertexBuffer().duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN);
					ByteBuffer b = mine.vertexBuffer().duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN);
					quads += a.remaining() / 112;
					if (a.remaining() != b.remaining()) {
						order++;
						if (first.isEmpty()) first = "size " + a.remaining() + " vs " + b.remaining() + " in " + job.pos + " " + entry.getKey();
						continue;
					}
					for (int v = 0, n = a.remaining() / 28; v < n; v++) {
						int pa = a.position() + v * 28, pb = b.position() + v * 28;
						boolean bad = false;
						for (int o = 0; o < 28; o += 4) {
							int x = a.getInt(pa + o), y = b.getInt(pb + o);
							if (x == y) continue;
							bad = true;
							if (o == 12) colors++; else if (o == 24) lights++; else positions++;
						}
						if (bad && first.isEmpty()) first = String.format("%s %s vertex %d at %.3f %.3f %.3f color %08x/%08x light %08x/%08x", job.pos, entry.getKey(), v,
							a.getFloat(pa), a.getFloat(pa + 4), a.getFloat(pa + 8), a.getInt(pa + 12), b.getInt(pb + 12), a.getInt(pa + 24), b.getInt(pb + 24));
					}
				}
				expected.values().forEach(MeshData::close);
				results.release();
				pack.discardAll();
				reference.discardAll();
				sections++;
			}
		} finally {
			corrected.setBoolean(null, was);
			set(config, "terrainMultiDraw", multi);
			set(config, "terrainDirectionalFaceCulling", buckets);
		}
		return "sections=" + sections + " quads=" + quads + " layerMismatch=" + order + " positionOrUv=" + positions
			+ " color=" + colors + " light=" + lights + " first: " + first;
	}

	private static boolean set(Object config, String name, boolean value) throws ReflectiveOperationException {
		Field field = config.getClass().getField(name);
		boolean old = field.getBoolean(config);
		field.setBoolean(config, value);
		return old;
	}

	private static java.util.Map<ChunkSectionLayer, MeshData> vanilla(SectionCompiler compiler, Job job, SectionBufferBuilderPack builders) throws Exception {
		BlockStateModelSet models = (BlockStateModelSet) find(compiler, "BlockStateModelSet");
		java.util.Map<ChunkSectionLayer, BufferBuilder> started = new java.util.EnumMap<>(ChunkSectionLayer.class);
		java.util.function.Function<ChunkSectionLayer, BufferBuilder> layers = layer -> started.computeIfAbsent(layer,
			l -> new BufferBuilder(builders.buffer(l), com.mojang.blaze3d.PrimitiveTopology.QUADS, l.vertexFormat()));
		BlockModelLighter.enableCaching();
		ModelBlockRenderer blocks = new ModelBlockRenderer(true, true, (BlockColors) find(compiler, "BlockColors"));
		FluidRenderer fluids = new FluidRenderer((FluidStateModelSet) find(compiler, "FluidStateModelSet"));
		BlockPos min = job.pos.origin();
		for (BlockPos pos : BlockPos.betweenClosed(min, min.offset(15, 15, 15))) {
			BlockState state = job.region.getBlockState(pos);
			if (state.isAir()) continue;
			if (!state.getFluidState().isEmpty()) fluids.tesselate(job.region, pos, layers::apply, state, state.getFluidState());
			if (state.getRenderShape() != RenderShape.MODEL) continue;
			boolean opaque = ModelBlockRenderer.forceOpaque(Minecraft.getInstance().options.cutoutLeaves().get(), state);
			blocks.tesselateBlock((x, y, z, quad, instance) -> layers.apply(opaque ? ChunkSectionLayer.SOLID : quad.materialInfo().layer())
				.putBlockBakedQuad(x, y, z, quad, instance), pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15, job.region, pos, state, models.get(state), state.getSeed(pos));
		}
		BlockModelLighter.clearCache();
		java.util.Map<ChunkSectionLayer, MeshData> meshes = new java.util.EnumMap<>(ChunkSectionLayer.class);
		started.forEach((layer, builder) -> {
			MeshData mesh = builder.build();
			if (mesh != null) meshes.put(layer, mesh);
		});
		return meshes;
	}

	private static Object find(Object owner, String type) throws IllegalAccessException {
		for (Field field : owner.getClass().getDeclaredFields()) {
			if (!field.getType().getSimpleName().equals(type)) continue;
			field.setAccessible(true);
			return field.get(owner);
		}
		throw new IllegalStateException("No " + type + " in " + owner.getClass());
	}
}
