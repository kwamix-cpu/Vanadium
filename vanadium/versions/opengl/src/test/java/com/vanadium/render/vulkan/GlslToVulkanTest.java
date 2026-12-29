package com.vanadium.render.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class GlslToVulkanTest {
	private static final String VERTEX = """
		#version 330
		layout(std140) uniform Projection {
		    mat4 ProjMat;
		};
		in vec3 Position;
		in vec2 UV0;
		uniform sampler2D Sampler2; // light
		uniform isamplerBuffer Faces;
		out vec2 texCoord0;
		flat out vec4 vertexColor;
		void main() {
		    gl_Position = ProjMat * vec4(Position, 1.0) + float(gl_VertexID);
		}
		""";
	private static final String FRAGMENT = """
		#version 330
		uniform sampler2D Sampler0;
		uniform sampler2D Sampler2;
		flat in vec4 vertexColor;
		in vec2 texCoord0;
		out vec4 fragColor;
		vec4 read(sampler2D sampler, vec2 at) { return texture(sampler, at); }
		void main() { fragColor = read(Sampler0, texCoord0) * vertexColor; }
		""";

	@Test
	void bothStagesUseTheSameNumbers() {
		var translator = new GlslToVulkan(List.of("Position", "UV0"), List.of("", ""));
		String vertex = translator.vertex(VERTEX), fragment = translator.fragment(FRAGMENT);
		assertTrue(vertex.contains("layout(std140, set = 0, binding = 0) uniform Projection {"), vertex);
		assertTrue(vertex.contains("layout(location = 1) in vec2 UV0;"), vertex);
		assertTrue(vertex.contains("layout(location = 0) out vec2 texCoord0;"), vertex);
		assertTrue(fragment.contains("layout(location = 0) in vec2 texCoord0;"), fragment);
		assertTrue(vertex.contains("layout(location = 1) flat out vec4 vertexColor;"), vertex);
		assertTrue(fragment.contains("layout(location = 1) flat in vec4 vertexColor;"), fragment);
		assertTrue(fragment.contains("layout(location = 0) out vec4 fragColor;"), fragment);
		String shared = "layout(set = 0, binding = 1) uniform sampler2D Sampler2;";
		assertTrue(vertex.contains(shared), vertex);
		assertTrue(fragment.contains(shared), fragment);
		assertEquals(List.of("Projection", "Sampler2", "Faces", "Sampler0"), translator.inputs().stream().map(GlslToVulkan.Input::name).toList());
		assertEquals(GlslToVulkan.Kind.TEXELS, translator.inputs().get(2).kind());
	}

	@Test
	void depthAndNamesFollowVulkan() {
		var translator = new GlslToVulkan(List.of("Position", "UV0"), List.of("", ""));
		String vertex = translator.vertex(VERTEX);
		assertTrue(vertex.startsWith("#version 450"), vertex);
		assertTrue(vertex.contains("gl_VertexIndex"), vertex);
		assertTrue(vertex.contains("gl_Position.z = (gl_Position.z + gl_Position.w) * 0.5;"), vertex);
		String fragment = translator.fragment(FRAGMENT);
		assertTrue(fragment.contains("texture(sampler_, at)"), fragment);
		assertTrue(fragment.contains("sampler2D sampler_"), fragment);
	}

	@Test
	void attributesTheVerticesLackAreConstant() {
		var translator = new GlslToVulkan(List.of("Position"), List.of(""));
		String vertex = translator.vertex(VERTEX);
		assertTrue(vertex.contains("const vec2 UV0 = vec2(0);"), vertex);
		assertFalse(vertex.contains("in vec2 UV0"), vertex);
	}

	@Test
	void wholeNumbersBecomeFractionsInTheShader() {
		var translator = new GlslToVulkan(List.of("Position", "UV0"), List.of("", "i"));
		String vertex = translator.vertex(VERTEX);
		assertTrue(vertex.contains("layout(location = 1) in ivec2 vanadium_UV0; vec2 UV0 = vec2(vanadium_UV0);"), vertex);
	}
}
