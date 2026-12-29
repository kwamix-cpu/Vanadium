package com.vanadium.render.vulkan;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rewrites the game's OpenGL shaders so that a Vulkan compiler takes them. OpenGL matches everything by
 * name when it links a program. Vulkan wants numbers, so both stages of a pair are numbered together.
 */
final class GlslToVulkan {
	enum Kind { BLOCK, TEXELS, SAMPLER }

	/** Something the shaders read, at its position in the descriptor set. */
	record Input(String name, Kind kind) {}

	private static final Pattern COMMENT = Pattern.compile("/\\*.*?\\*/|//[^\\n]*", Pattern.DOTALL);
	private static final Pattern VERSION = Pattern.compile("^\\s*#version[^\\n]*", Pattern.MULTILINE);
	private static final Pattern BLOCK = Pattern.compile("(?:layout\\s*\\(([^)]*)\\)\\s*)?\\buniform\\s+(\\w+)\\s*\\{");
	private static final Pattern OPAQUE = Pattern.compile("(?:layout\\s*\\([^)]*\\)\\s*)?\\buniform\\s+(?:(?:lowp|mediump|highp)\\s+)?([iu]?(?:sampler\\w+))\\s+(\\w+)\\s*;");
	private static final Pattern VARYING = Pattern.compile(
		"^([ \\t]*)((?:(?:flat|smooth|noperspective|centroid|invariant)\\s+)*)(in|out)\\s+((?:(?:lowp|mediump|highp)\\s+)?\\w+)\\s+([^;(){}]+);", Pattern.MULTILINE);
	private static final Pattern MAIN = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void)?\\s*\\)");

	/** Plain names in the game's version of GLSL, but not in the newer one. */
	private static final Pattern NOW_RESERVED = Pattern.compile("\\b(sampler|sample|buffer|shared|precise|patch|subroutine|coherent|restrict|readonly|writeonly)\\b");

	private final Map<String, Integer> varyings = new HashMap<>();
	private int nextVarying;
	private final Map<String, Input> inputs = new LinkedHashMap<>();
	private final List<String> attributes;
	private final List<String> whole;

	/**
	 * {@code attributes} are the names of the vertex format, in order. {@code whole} says for each whether it
	 * reaches the shader as whole numbers: "i" with a sign, "u" without, or empty.
	 */
	GlslToVulkan(List<String> attributes, List<String> whole) {
		this.attributes = attributes;
		this.whole = whole;
	}

	List<Input> inputs() {
		return new ArrayList<>(inputs.values());
	}

	String vertex(String source) {
		String text = common(source);
		text = varyings(text, true);
		text = text.replaceAll("\\bgl_VertexID\\b", "gl_VertexIndex").replaceAll("\\bgl_InstanceID\\b", "gl_InstanceIndex");
		// OpenGL's depth goes from -1 to 1 before it is stored, Vulkan's from 0 to 1.
		return MAIN.matcher(text).replaceAll("void vanadium_main()")
			+ "\nvoid main() {\n\tvanadium_main();\n\tgl_Position.z = (gl_Position.z + gl_Position.w) * 0.5;\n}\n";
	}

	String fragment(String source) {
		return varyings(common(source), false);
	}

	private String common(String source) {
		String text = COMMENT.matcher(source).replaceAll(" ");
		text = VERSION.matcher(text).replaceFirst("#version 450");
		text = NOW_RESERVED.matcher(text).replaceAll("$1_");
		text = BLOCK.matcher(text).replaceAll(match -> {
			String layout = match.group(1) == null ? "std140" : match.group(1);
			return "layout(" + layout + ", set = 0, binding = " + binding(match.group(2), Kind.BLOCK) + ") uniform " + match.group(2) + " {";
		});
		return OPAQUE.matcher(text).replaceAll(match -> {
			Kind kind = match.group(1).endsWith("samplerBuffer") ? Kind.TEXELS : Kind.SAMPLER;
			return "layout(set = 0, binding = " + binding(match.group(2), kind) + ") uniform " + match.group(1) + " " + match.group(2) + ";";
		});
	}

	private int binding(String name, Kind kind) {
		inputs.putIfAbsent(name, new Input(name, kind));
		int index = 0;
		for (String known : inputs.keySet()) {
			if (known.equals(name)) return index;
			index++;
		}
		throw new AssertionError();
	}

	private String varyings(String text, boolean vertex) {
		return VARYING.matcher(text).replaceAll(match -> {
			boolean in = match.group(3).equals("in");
			StringBuilder lines = new StringBuilder(match.group(1));
			int outputs = 0;
			for (String declared : match.group(5).split(",")) {
				String variable = declared.strip();
				String name = variable.replaceAll("[\\s\\[].*", "");
				int location;
				if (vertex && in) {
					location = attributes.indexOf(name);
					if (location < 0) {
						lines.append(missing(match.group(4), variable));
						continue;
					}
					String kind = whole.get(location), type = match.group(4);
					if (!kind.isEmpty() && (type.startsWith("vec") || type.equals("float"))) {
						// Vulkan does not turn whole numbers into the fractions that the shader wants.
						String read = type.equals("float") ? kind.equals("i") ? "int" : "uint" : kind + type;
						lines.append("layout(location = ").append(location).append(") in ").append(read).append(" vanadium_").append(name).append("; ")
							.append(type).append(' ').append(name).append(" = ").append(type).append("(vanadium_").append(name).append("); ");
						continue;
					}
				}
				else if (!vertex && !in) location = outputs++;
				else location = varying(name, slots(match.group(4)) * length(variable));
				lines.append("layout(location = ").append(location).append(") ").append(match.group(2)).append(match.group(3))
					.append(' ').append(match.group(4)).append(' ').append(variable).append("; ");
			}
			return Matcher.quoteReplacement(lines.toString());
		});
	}

	/** What OpenGL gives a shader for an attribute that the vertices do not have. */
	private static String missing(String type, String variable) {
		String zero = type.endsWith("4") ? "(0, 0, 0, 1)" : "(0)";
		return "const " + type + " " + variable + " = " + type.replaceAll(".*\\s", "") + zero + "; ";
	}

	private int varying(String name, int slots) {
		Integer known = varyings.get(name);
		if (known != null) return known;
		int location = nextVarying;
		nextVarying += slots;
		varyings.put(name, location);
		return location;
	}

	private static int slots(String type) {
		return type.contains("mat2") ? 2 : type.contains("mat3") ? 3 : type.contains("mat4") ? 4 : 1;
	}

	private static int length(String variable) {
		Matcher array = Pattern.compile("\\[\\s*(\\d+)\\s*]").matcher(variable);
		return array.find() ? Integer.parseInt(array.group(1)) : 1;
	}
}
