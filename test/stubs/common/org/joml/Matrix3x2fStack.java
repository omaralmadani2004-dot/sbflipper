package org.joml;
/** Stub that tracks translate + uniform scale so tests can map drawn positions to the screen. */
public class Matrix3x2fStack {
	public float tx, ty, sx = 1, sy = 1;
	private final java.util.ArrayDeque<float[]> stack = new java.util.ArrayDeque<>();
	public Matrix3x2fStack pushMatrix() { stack.push(new float[]{tx, ty, sx, sy}); return this; }
	public Matrix3x2fStack popMatrix() { float[] f = stack.pop(); tx = f[0]; ty = f[1]; sx = f[2]; sy = f[3]; return this; }
	public Matrix3x2fStack translate(float x, float y) { tx += x * sx; ty += y * sy; return this; }
	public Matrix3x2fStack scale(float x, float y) { sx *= x; sy *= y; return this; }
}
