/**
 * Copyright (c) 2017--2026, Stephan Saalfeld
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * 1. Redistributions of source code must retain the above copyright notice,
 *    this list of conditions and the following disclaimer.
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR CONTRIBUTORS BE
 * LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
 * CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
 * SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
 * INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
 * CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
 * ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
 * POSSIBILITY OF SUCH DAMAGE.
 */
package org.janelia.saalfeldlab.n5.jpeg;

/**
 * Full-range RGB / YCbCr conversion of interleaved 8-bit samples as specified
 * by JFIF (ITU-T T.871, section 7).
 */
final class JPEGColor {

	private JPEGColor() {}

	/**
	 * @param rgb
	 *            interleaved R, G, B samples
	 * @return new array of interleaved Y, Cb, Cr samples
	 */
	static byte[] rgbToYCbCr(final byte[] rgb) {

		final byte[] ycc = new byte[rgb.length];
		for (int i = 0; i + 2 < rgb.length; i += 3) {
			final double r = rgb[i] & 0xff;
			final double g = rgb[i + 1] & 0xff;
			final double b = rgb[i + 2] & 0xff;
			ycc[i] = clamp(0.299 * r + 0.587 * g + 0.114 * b);
			ycc[i + 1] = clamp(-0.299 / 1.772 * r - 0.587 / 1.772 * g + 0.5 * b + 128);
			ycc[i + 2] = clamp(0.5 * r - 0.587 / 1.402 * g - 0.114 / 1.402 * b + 128);
		}
		return ycc;
	}

	/**
	 * @param ycc
	 *            interleaved Y, Cb, Cr samples
	 * @return new array of interleaved R, G, B samples
	 */
	static byte[] yCbCrToRgb(final byte[] ycc) {

		final byte[] rgb = new byte[ycc.length];
		for (int i = 0; i + 2 < ycc.length; i += 3) {
			final double y = ycc[i] & 0xff;
			final double cb = (ycc[i + 1] & 0xff) - 128;
			final double cr = (ycc[i + 2] & 0xff) - 128;
			rgb[i] = clamp(y + 1.402 * cr);
			rgb[i + 1] = clamp(y - 0.114 * 1.772 / 0.587 * cb - 0.299 * 1.402 / 0.587 * cr);
			rgb[i + 2] = clamp(y + 1.772 * cb);
		}
		return rgb;
	}

	private static byte clamp(final double v) {

		final long r = Math.round(v);
		return (byte)(r < 0 ? 0 : r > 255 ? 255 : r);
	}
}
