precision highp float;

attribute vec3 aPosition;  // Particle position: x, y, z
attribute float aSpeed;    // Particle speed
attribute float aAlpha;    // Particle alpha
attribute vec2 aCorner;    // Which corner of the particle's square this vertex is, -1 or +1 on both axes

uniform mat4 uMVPMatrix;   // Model-View-Projection matrix
uniform float uScaleSize;  // Scale in relation to dpi
uniform vec2 uPixelSize;   // Size of one pixel in clip space: 2 / viewport width, 2 / viewport height

varying float vAlpha;      // Pass alpha to the fragment shader
varying vec2 vTexCoord;    // Texture coordinate within the particle's square

void main() {
    // Set the position using the MVP matrix
    gl_Position = uMVPMatrix * vec4(aPosition, 1.0);

    // Particle size in pixels, same as the original's point size (scaled by density)
    float pointSize = 1.0 + aSpeed * uScaleSize * 2500.0;

    // The original drew point sprites pointSize pixels wide. This draws the same square as two
    // triangles: many phone GPUs drop a point sprite as a whole as soon as its center leaves the
    // screen, so bubbles vanished at the edges while part of them was still visible.
    // (Times w, so the offset is still pointSize pixels after the perspective divide.)
    gl_Position.xy += aCorner * (pointSize * 0.5) * uPixelSize * gl_Position.w;

    // Same orientation as gl_PointCoord, which starts in the upper left corner
    vTexCoord = vec2(aCorner.x + 1.0, 1.0 - aCorner.y) * 0.5;

    // Pass the alpha to the fragment shader
    vAlpha = aAlpha; // Alpha decreases with lifetime
}
