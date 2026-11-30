#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:light.glsl>
#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#include <minecraft:sample_lightmap.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec4 Color;
layout(location = 2) in vec2 UV0;
layout(location = 3) in ivec2 UV1;
layout(location = 4) in ivec2 UV2;
#ifdef GLINT_SPECIAL
layout(location = 5) in vec2 UV3;
#endif
layout(location = 6) in vec3 Normal;

layout(location = 2) out vec4 vertexColor;
layout(location = 5) out vec2 texCoord0;
#ifndef OIT_ALPHA_ONLY
uniform sampler2D Sampler1;
uniform sampler2D Sampler2;
layout(location = 0) out float sphericalVertexDistance;
layout(location = 1) out float cylindricalVertexDistance;
layout(location = 3) out vec4 lightMapColor;
layout(location = 4) out vec4 overlayColor;
#endif
#ifdef GLINT
layout(location = 6) out vec2 texCoordGlint;
#endif

bool matchesTint(vec3 color, vec3 marker) {
    return all(lessThan(abs(color * 255.0 - marker), vec3(0.25)));
}

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    texCoord0 = UV0;
    vertexColor = minecraft_mix_light(Light0_Direction, Light1_Direction, Normal, Color);

#ifndef OIT_ALPHA_ONLY
    sphericalVertexDistance = fog_spherical_distance(Position);
    cylindricalVertexDistance = fog_cylindrical_distance(Position);
    lightMapColor = sample_lightmap(Sampler2, UV2);
    overlayColor = texelFetch(Sampler1, UV1, 0);

    if (matchesTint(Color.rgb, vec3(43, 73, 211))) {
        // Neutralize the marker, then add a soft specular response in the same space as the vanilla lights.
        vec3 view = normalize(-Position + vec3(0.001, 0.002, 0.003));
        vec3 halfVector = normalize(view + normalize(Light0_Direction) + vec3(0.001, 0.002, 0.003));
        float highlight = pow(max(dot(normalize(Normal), halfVector), 0.0), 22.0);
        vertexColor = minecraft_mix_light(Light0_Direction, Light1_Direction, Normal, vec4(1.0, 1.0, 1.0, Color.a));
        vertexColor.rgb *= 0.99 + 0.55 * highlight;
    } else if (matchesTint(Color.rgb, vec3(81, 230, 42))) {
        vertexColor = vec4(0.91, 1.0, 0.94, Color.a);
        lightMapColor.rgb = max(lightMapColor.rgb, vec3(0.49, 0.64, 0.54));
    } else if (matchesTint(Color.rgb, vec3(203, 57, 123))) {
        // UI accent layers read at inventory scale without flattening the icon beneath them.
        vertexColor = vec4(1.12, 1.10, 1.08, Color.a);
        lightMapColor = vec4(1.0);
    }
#endif

#ifdef GLINT
#ifdef GLINT_SPECIAL
    texCoordGlint = (TextureMat * vec4(UV3, 0.0, 1.0)).xy;
#else
    texCoordGlint = (TextureMat * vec4(UV0, 0.0, 1.0)).xy;
#endif
#endif
}
