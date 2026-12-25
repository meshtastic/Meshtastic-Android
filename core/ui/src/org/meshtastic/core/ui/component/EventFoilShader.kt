/*
 * Copyright (c) 2026 Meshtastic LLC
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package org.meshtastic.core.ui.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/**
 * The luminance a foil pixel may have under [text], black or white. Both limits keep that text at 4.5:1 even at 80%
 * opacity. A flat [base] already outside them is the limit instead, so foil never reads worse than the flat color.
 */
internal fun foilLuminanceRange(base: Color, text: Color?): ClosedFloatingPointRange<Float> = when {
    text == null -> 0f..1f
    text.luminance() > base.luminance() -> 0f..maxOf(MAX_UNDER_WHITE, base.luminance())
    else -> minOf(MIN_UNDER_BLACK, base.luminance())..1f
}

private const val MAX_UNDER_WHITE = 0.11f
private const val MIN_UNDER_BLACK = 0.25f

/**
 * Thin-film foil in the subset that AGSL and SkSL share: warped noise is the film's thickness, thickness picks both the
 * palette color and the interference tint, and tilt slides a diagonal light band and turns the glitter.
 */
internal const val FOIL_SHADER =
    """
uniform float2 size;
uniform float pxPerDp;
uniform float2 tilt;
uniform float3 base;
uniform float3 palette[$FOIL_PALETTE_SIZE];
uniform float stops;
uniform float2 luminance;

float hash(float2 p) {
    float2 q = fract(p * float2(0.1031, 0.1130));
    q += dot(q, q.yx + 33.33);
    return fract((q.x + q.y) * q.x);
}

float noise(float2 p) {
    float2 cell = floor(p);
    float2 f = fract(p);
    float2 s = f * f * (3.0 - 2.0 * f);
    float top = mix(hash(cell), hash(cell + float2(1.0, 0.0)), s.x);
    float bottom = mix(hash(cell + float2(0.0, 1.0)), hash(cell + float2(1.0, 1.0)), s.x);
    return mix(top, bottom, s.y);
}

float fbm(float2 p) {
    float sum = 0.0;
    float amplitude = 0.5;
    for (int i = 0; i < 4; i++) {
        sum += amplitude * noise(p);
        p = p * 2.03 + 17.0;
        amplitude *= 0.5;
    }
    return sum / 0.9375;
}

float3 paletteAt(float x) {
    float position = clamp(x, 0.0, 1.0) * (stops - 1.0);
    float3 color = palette[0];
    for (int i = 1; i < $FOIL_PALETTE_SIZE; i++) {
        color = mix(color, palette[i], clamp(position - float(i - 1), 0.0, 1.0));
    }
    return color;
}

float3 toLinear(float3 c) {
    return mix(c / 12.92, pow((c + 0.055) / 1.055, float3(2.4)), step(float3(0.04045), c));
}

float3 toSrgb(float3 c) {
    return mix(c * 12.92, 1.055 * pow(max(c, float3(0.0)), float3(1.0 / 2.4)) - 0.055, step(float3(0.0031308), c));
}

// Repeats the light band, so a steep tilt brings the next one in instead of leaving the foil dark.
float wrap(float x) {
    return (fract(x / 1.2 + 0.5) - 0.5) * 1.2;
}

half4 main(float2 position) {
    float2 dp = position / pxPerDp;
    // Stretched along the light band, so the film reads as brushed metal instead of a puddle.
    float2 p = float2(dp.x + 0.35 * dp.y, dp.y - 0.35 * dp.x) / float2(150.0, 260.0);
    float2 warp = float2(fbm(p + tilt * 0.3), fbm(p + float2(5.2, 1.3) - tilt * 0.3));
    float thickness = fbm(p + 0.8 * warp);
    float turn = tilt.x + 0.7 * tilt.y;

    float2 uv = position / size;
    float across = uv.x + 0.25 * (uv.y - 0.5);
    float wide = wrap(across - 0.68 - 1.3 * turn);
    float narrow = wrap(across - 0.3 - 1.3 * turn);
    float light = exp(-wide * wide * 16.0) + 0.45 * exp(-narrow * narrow * 90.0);

    float3 film = 0.5 + 0.5 * cos(6.2832 * (thickness * 1.6 + across * 0.9 - turn) * float3(1.0, 1.18, 1.44));
    float ramp = 0.5 - 0.5 * cos(6.2832 * (thickness * 0.9 + across * 0.45 - turn * 0.6));
    float3 color = mix(base, paletteAt(ramp), clamp(0.22 + 0.5 * light, 0.0, 0.7));
    color += (film - 0.5) * (0.1 + 0.24 * light);
    color = 1.0 - (1.0 - clamp(color, 0.0, 1.0)) * (1.0 - light * mix(float3(0.3), film, 0.5) * 0.6);

    float2 grid = dp / 5.0;
    float2 cell = floor(grid);
    float seed = hash(cell);
    float2 center = 0.25 + 0.5 * float2(hash(cell + 31.0), hash(cell + 57.0));
    float dotMask = 1.0 - smoothstep(0.03, 0.03 + 0.12 * seed, length(fract(grid) - center));
    float facing = 0.5 + 0.5 * cos(6.2832 * (seed * 7.0 + turn * (2.0 + 4.0 * seed)));
    float glint = dotMask * smoothstep(0.75, 1.0, facing);
    color += glint * (0.12 + 0.6 * light) * (0.6 + 0.4 * film);
    color += (hash(floor(position) + 13.0) - 0.5) * 0.02;

    float3 linear = toLinear(clamp(color, 0.0, 1.0));
    float y = max(dot(linear, float3(0.2126, 0.7152, 0.0722)), 0.0001);
    // Rolls off toward the ceiling, since a hard cut would flatten the light band into one tone.
    float rolled = luminance.y * (1.0 - exp(-y / luminance.y));
    linear *= mix(rolled / y, 1.0, step(1.0, luminance.y));
    linear = mix(linear, float3(1.0), clamp((luminance.x - y) / (1.0001 - y), 0.0, 1.0));
    return half4(half3(toSrgb(linear)), 1.0);
}
"""
