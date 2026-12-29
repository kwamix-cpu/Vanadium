#version 330

// One model instance: tint, light, overlay and texture mapping, then the pose of every part.
// The layout is InstanceRecordLayout. Data[0].x is the number of texels per instance.
in vec3 Position;
in vec2 UV0;
in ivec2 PartFace;

layout(std140) uniform VanadiumInstances {
    uvec4 Data[VANADIUM_TEXELS];
};

// The glint draws over its surface with depth EQUAL, from another program.
invariant gl_Position;

int vanadiumInstance() {
    return 1 + gl_InstanceID * int(Data[0].x);
}

int vanadiumPart() {
    return vanadiumInstance() + 2 + PartFace.x * 4;
}

vec3 vanadiumPosition() {
    int part = vanadiumPart();
    vec4 local = vec4(Position, 1.0);
    return vec3(dot(uintBitsToFloat(Data[part]), local), dot(uintBitsToFloat(Data[part + 1]), local),
        dot(uintBitsToFloat(Data[part + 2]), local));
}

// Hidden parts end up outside every clip plane.
bool vanadiumHidden() {
    return Data[vanadiumPart() + 3].w == 0u;
}

vec3 vanadiumNormal() {
    uint axis = Data[vanadiumPart() + 3][PartFace.y >> 1];
    ivec3 bytes = ivec3(int(axis << 24u) >> 24, int(axis << 16u) >> 24, int(axis << 8u) >> 24);
    return max(vec3(bytes) / 127.0, vec3(-1.0)) * ((PartFace.y & 1) != 0 ? -1.0 : 1.0);
}

vec4 vanadiumColor() {
    uint argb = Data[vanadiumInstance()].x;
    return vec4(float((argb >> 16u) & 255u), float((argb >> 8u) & 255u), float(argb & 255u), float(argb >> 24u)) / 255.0;
}

ivec2 vanadiumLight() {
    uint light = Data[vanadiumInstance()].y;
    return ivec2(int(light << 16u) >> 16, int(light) >> 16);
}

ivec2 vanadiumOverlay() {
    uint overlay = Data[vanadiumInstance()].z;
    return ivec2(int(overlay << 16u) >> 16, int(overlay) >> 16);
}

vec2 vanadiumUv() {
    vec4 map = uintBitsToFloat(Data[vanadiumInstance() + 1]);
    return vec2(map.x + map.y * UV0.x, map.z + map.w * UV0.y);
}
