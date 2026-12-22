#version 430
#extension GL_ARB_separate_shader_objects : enable
#extension GL_ARB_shading_language_420pack : enable

precision mediump int;
precision mediump float;

#include <metaSpatialSdkFragmentBase.glsl>
#include <data/shaders/common.glsl>
#include <metaSpatialSdkCommon.glsl>

/*
 * Room shader with real-time Bigscreen-style screen illumination.
 *
 * Optimized for Adreno GPUs on Meta Quest 3S (90-120 Hz stereo):
 *   - Uses mediump (FP16) for colour, normal and shading math (2x ALU throughput on Adreno),
 *     keeping highp only for world-space positions and view/light vectors.
 *   - Samples a 2x2 grid of blurred screen quadrants (4 hardware-mipmapped lookups) for smooth
 *     left/right/top/bottom colour spill, plus 1 soft specular sample only on glossy materials.
 *
 * Uniform packing in standard `g_MaterialUniform` slots:
 *   albedoFactor           = (houseLightLevel, screenGlowGain, specularStrength, specularRoughness)
 *   emissiveFactor         = (screenCenter.x, screenCenter.y, screenCenter.z, screenHalfWidth)
 *   emissiveUVTransformM00 = (screenHalfHeight, stereoScaleU, stereoScaleV, maxMipLevel)
 *   emissiveUVTransformM10 = (stereoOffsetU, stereoOffsetV, roomMode, diffuseBoost)
 */

mediump vec3 sampleScreenColor(mediump vec2 uv, mediump float lod, mediump vec2 stereoScale, mediump vec2 stereoOffset) {
  mediump vec2 clamped = clamp(uv, vec2(0.03), vec2(0.97));
  mediump vec2 videoUv = clamped * stereoScale + stereoOffset;
  mediump vec3 col = max(textureLod(emissive, videoUv, lod).rgb, vec3(0.0));
  mediump float luma = dot(col, vec3(0.2126, 0.7152, 0.0722));
  return max(vec3(0.0), mix(vec3(luma), col, 1.40));
}

void main() {
  mediump vec4 baseTex = texture(albedoSampler, vertexOut.albedoCoord);
  mediump float alphaCutoff = g_MaterialUniform.alphaParams.y;
  if (alphaCutoff > 0.0 && baseTex.a < alphaCutoff) {
    discard;
  }

  mediump float houseLightLevel   = g_MaterialUniform.albedoFactor.x;
  mediump float screenGlowGain    = g_MaterialUniform.albedoFactor.y;
  mediump float specularStrength  = g_MaterialUniform.albedoFactor.z;
  mediump float specularRoughness = clamp(g_MaterialUniform.albedoFactor.w, 0.12, 0.98);

  highp vec3  screenCenter     = g_MaterialUniform.emissiveFactor.xyz;
  highp float screenHalfWidth  = max(g_MaterialUniform.emissiveFactor.w, 0.1);
  highp float screenHalfHeight = max(g_MaterialUniform.emissiveUVTransformM00.x, 0.1);
  mediump vec2  stereoScale    = g_MaterialUniform.emissiveUVTransformM00.yz;
  mediump float maxMip         = g_MaterialUniform.emissiveUVTransformM00.w;
  mediump vec2  stereoOffset   = g_MaterialUniform.emissiveUVTransformM10.xy;
  mediump float roomMode       = g_MaterialUniform.emissiveUVTransformM10.z;
  mediump float diffuseBoost   = g_MaterialUniform.emissiveUVTransformM10.w;

  // 1. Baked house lights (identical to the unlit room when screenGlowGain == 0).
  mediump vec3 color = baseTex.rgb * vertexOut.color.rgb * houseLightLevel;

  // 2. Real-time area light + soft grain-modulated specular reflection from the screen.
  if (screenGlowGain > 0.001) {
    highp vec3 P = vertexOut.worldPosition;
    highp vec3 eyeVec = getEyePosition() - P;
    mediump vec3 V = normalize(eyeVec);
    mediump vec3 N = normalize(vertexOut.worldNormal);
    if (dot(N, V) < 0.0) N = -N;

    // Subtle screen-space micro-bump from texture luminance gradients so leather grain & fabric
    // catch screen light naturally instead of looking smooth/rubbery, skipped on distant matte surfaces.
    mediump float texLuma = dot(baseTex.rgb, vec3(0.299, 0.587, 0.114));
    if (specularStrength > 0.06 && dot(eyeVec, eyeVec) < 56.0) {
      highp vec3 dPdx = dFdx(P);
      highp vec3 dPdy = dFdy(P);
      mediump float dHdx = dFdx(texLuma);
      mediump float dHdy = dFdy(texLuma);
      highp vec3 r1 = cross(dPdy, vec3(N));
      highp vec3 r2 = cross(vec3(N), dPdx);
      highp float det = dot(dPdx, r1);
      mediump float bumpStrength = mix(0.22, 0.08, step(0.5, roomMode));
      if (abs(det) > 1e-6) {
        highp vec3 surfGrad = sign(det) * (dHdx * r1 + dHdy * r2);
        N = normalize(vec3(N) - (surfGrad / abs(det)) * bumpStrength);
        if (dot(N, V) < 0.0) N = -N;
      }
    }

    mediump float screenOcclusion = clamp(vertexOut.color.a, 0.0, 1.0);
    highp float invScreenScale = 1.0 / max(screenHalfWidth + screenHalfHeight, 1.0);
    mediump float diffuseLod = clamp(maxMip - 1.0, 0.0, maxMip);

    // 2x2 grid of blurred screen quadrants (4 lookups -> full left/right/top/bottom colour spill).
    mediump vec3 diffuseIrradiance = vec3(0.0);
    mediump vec3 avgScreenColor = vec3(0.0);
    for (int iy = 0; iy < 2; ++iy) {
      mediump float pv = (iy == 0) ? 0.25 : 0.75;
      highp float py = screenCenter.y + ((iy == 0) ? 0.5 : -0.5) * screenHalfHeight;
      for (int ix = 0; ix < 2; ++ix) {
        mediump float pu = (ix == 0) ? 0.22 : 0.78;
        highp float px = screenCenter.x + ((ix == 0) ? -0.56 : 0.56) * screenHalfWidth;

        mediump vec3 patchColor = sampleScreenColor(vec2(pu, pv), diffuseLod, stereoScale, stereoOffset);
        avgScreenColor += patchColor;

        highp vec3 toPatch = vec3(px, py, screenCenter.z) - P;
        highp float distSq = max(dot(toPatch, toPatch), 0.0025);
        highp float invDist = inversesqrt(distSq);
        mediump vec3 L = toPatch * invDist;

        mediump float emitCos = clamp((L.z + 0.12) * 0.8928, 0.0, 1.0);
        mediump float catchCos = clamp((dot(N, L) + 0.22) * 0.8196, 0.0, 1.0);
        highp float normDistSq = distSq * invScreenScale * invScreenScale;
        mediump float atten = 1.0 / (0.32 + normDistSq * 1.35);

        diffuseIrradiance += patchColor * (emitCos * catchCos * atten);
      }
    }
    diffuseIrradiance *= 0.25;
    avgScreenColor *= 0.25;

    mediump float roomDepthFade = 1.0 / (1.0 + max(0.0, float(screenCenter.z - P.z) * float(invScreenScale) * 0.71));
    mediump vec3 bounceIrradiance = avgScreenColor * (0.14 * roomDepthFade * (0.45 + 0.55 * clamp(-N.z * 0.5 + 0.5, 0.0, 1.0)));

    mediump vec3 totalDiffuse = pow(max(diffuseIrradiance + bounceIrradiance, vec3(0.0)), vec3(0.70));

    mediump vec3 cinemaAlbedo = pow(max(baseTex.rgb, vec3(0.0005)), vec3(0.72)) * 0.62;
    mediump vec3 genericAlbedo = baseTex.rgb * vertexOut.color.rgb * 0.65;
    mediump vec3 screenAlbedo = mix(cinemaAlbedo, genericAlbedo, step(0.5, roomMode)) * diffuseBoost;

    mediump vec3 screenDiffuse = screenAlbedo * totalDiffuse;

    // Soft representative-point specular sheen modulated by surface grain.
    mediump vec3 screenSpecular = vec3(0.0);
    if (specularStrength > 0.01 && P.z < screenCenter.z + 0.08) {
      mediump vec3 R = reflect(-V, N);
      highp float zToScreen = max(screenCenter.z - P.z, 0.05);
      highp float t = zToScreen / max(float(R.z), 0.18);
      highp vec2 hitXY = P.xy + vec2(R.xy) * t;
      highp vec2 screenMin = screenCenter.xy - vec2(screenHalfWidth, screenHalfHeight);
      highp vec2 screenMax = screenCenter.xy + vec2(screenHalfWidth, screenHalfHeight);
      highp vec2 closestXY = clamp(hitXY, screenMin, screenMax);

      highp vec3 toSpec = vec3(closestXY, screenCenter.z) - P;
      highp float specDistSq = max(dot(toSpec, toSpec), 0.0025);
      mediump vec3 Lspec = toSpec * inversesqrt(specDistSq);

      mediump float specU = float(closestXY.x - screenCenter.x) / float(2.0 * screenHalfWidth) + 0.5;
      mediump float specV = 0.5 - float(closestXY.y - screenCenter.y) / float(2.0 * screenHalfHeight);
      mediump float specLod = clamp(mix(2.5, maxMip - 0.5, specularRoughness), 1.5, maxMip);
      mediump vec3 specColor = sampleScreenColor(vec2(specU, specV), specLod, stereoScale, stereoOffset);

      mediump float specAlign = clamp(dot(R, Lspec), 0.0, 1.0);
      mediump float specExp = mix(22.0, 2.2, specularRoughness);
      mediump float specLobe = pow(specAlign, specExp);

      mediump float NdotV = clamp(dot(N, V), 0.0, 1.0);
      mediump float oneMinusNV = 1.0 - NdotV;
      mediump float fresnel = 0.35 + 0.65 * (oneMinusNV * oneMinusNV * sqrt(oneMinusNV));
      mediump float facingScreen = clamp((dot(N, Lspec) + 0.15) * 0.8695, 0.0, 1.0) * clamp((Lspec.z + 0.05) * 0.9523, 0.0, 1.0);
      highp float specNormDistSq = specDistSq * invScreenScale * invScreenScale;
      mediump float specAtten = 1.0 / (0.35 + specNormDistSq * 0.95);
      mediump float grainMask = clamp(0.28 + 3.2 * texLuma, 0.28, 1.25);

      screenSpecular = specColor * (specLobe * fresnel * facingScreen * specAtten * grainMask * specularStrength * 0.55);
    }

    mediump vec3 screenContribution = (screenDiffuse + screenSpecular) * (screenGlowGain * screenOcclusion);
    screenContribution = screenContribution / (vec3(1.0) + screenContribution * 0.35);
    color += screenContribution;
  }

  // Subtle dithering prevents 8-bit colour banding in dark cinema gradients.
  ditherLinearRGB(1, color, gl_FragCoord.xy);

  outColor = vec4(color, max(g_MaterialUniform.alphaParams.x, baseTex.a));
}
