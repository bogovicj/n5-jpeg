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

import java.util.Arrays;
import java.util.Objects;

import org.janelia.saalfeldlab.n5.DataType;
import org.janelia.saalfeldlab.n5.N5Exception;
import org.janelia.saalfeldlab.n5.codec.BlockCodec;
import org.janelia.saalfeldlab.n5.codec.BlockCodecInfo;
import org.janelia.saalfeldlab.n5.codec.DataCodec;
import org.janelia.saalfeldlab.n5.codec.DataCodecInfo;
import org.janelia.saalfeldlab.n5.serialization.NameConfig;

import com.google.gson.annotations.SerializedName;

/**
 * The {@code jpeg} array-to-bytes codec, encoding each {@code uint8} chunk as a
 * baseline JPEG.
 * <p>
 * Implements the specification at
 * <a href="https://github.com/konstibob/zarr-extensions/blob/main/codecs/jpeg/README.md">zarr-extensions/codecs/jpeg</a>.
 * Supported chunk shapes are {@code (H, W)}, {@code (H, W, 1)} and
 * {@code (H, W, 3)} in C order, i.e. n5 block sizes {@code [W, H]},
 * {@code [1, W, H]} and {@code [3, W, H]}.
 * <p>
 * This codec is lossy.
 */
@NameConfig.Name(JPEGCodecInfo.TYPE)
public class JPEGCodecInfo implements BlockCodecInfo {

	private static final long serialVersionUID = -2694474838203187531L;

	public static final String TYPE = "jpeg";

	/**
	 * The default quality builders should use, per the specification.
	 */
	public static final int DEFAULT_QUALITY = 95;

	/**
	 * Largest chunk width or height representable in a JPEG frame header.
	 */
	public static final int MAX_DIMENSION = 65535;

	/**
	 * Color spaces, serialized as the lowercase names used by the
	 * specification.
	 */
	public enum ColorSpace {

		@SerializedName("grayscale") GRAYSCALE,
		@SerializedName("ycbcr") YCBCR,
		@SerializedName("rgb") RGB;

		public int numComponents() {

			return this == GRAYSCALE ? 1 : 3;
		}
	}

	@NameConfig.Parameter("quality")
	private final int quality;

	/**
	 * Gson deserializes unknown names to null, so an invalid value is reported
	 * as missing by {@link #validate()}.
	 */
	@NameConfig.Parameter("encoded_color_space")
	private final ColorSpace encodedColorSpace;

	@NameConfig.Parameter(value = "decoded_color_space", optional = true)
	private final ColorSpace decodedColorSpace;

	@NameConfig.Parameter("subsampling")
	private final int[][] subsampling;

	/**
	 * For deserialization only. Required parameters are left unset so that
	 * missing values are detected by {@link #validate()}.
	 */
	private JPEGCodecInfo() {

		quality = DEFAULT_QUALITY;
		encodedColorSpace = null;
		decodedColorSpace = null;
		subsampling = null;
	}

	/**
	 * @param quality
	 *            0-100
	 * @param encodedColorSpace
	 *            color space of the samples stored in the JPEG stream
	 * @param decodedColorSpace
	 *            color space of the array samples; if null, inferred from
	 *            {@code encodedColorSpace}
	 * @param subsampling
	 *            one {@code [horizontal, vertical]} sampling factor pair per
	 *            component
	 */
	public JPEGCodecInfo(
			final int quality,
			final ColorSpace encodedColorSpace,
			final ColorSpace decodedColorSpace,
			final int[][] subsampling) {

		this.quality = quality;
		this.encodedColorSpace = encodedColorSpace;
		this.decodedColorSpace = decodedColorSpace;
		this.subsampling = subsampling == null ? null : deepCopy(subsampling);
		validate();
	}

	/**
	 * Uses the inferred decoded color space and the default subsampling for
	 * {@code encodedColorSpace} (4:2:0 for {@code ycbcr}, none otherwise).
	 */
	public JPEGCodecInfo(final int quality, final ColorSpace encodedColorSpace) {

		this(quality, encodedColorSpace, null, defaultSubsampling(encodedColorSpace));
	}

	/**
	 * Uses {@link #DEFAULT_QUALITY}, the inferred decoded color space and the
	 * default subsampling for {@code encodedColorSpace}.
	 */
	public JPEGCodecInfo(final ColorSpace encodedColorSpace) {

		this(DEFAULT_QUALITY, encodedColorSpace);
	}

	public static JPEGCodecInfo grayscale(final int quality) {

		return new JPEGCodecInfo(quality, ColorSpace.GRAYSCALE);
	}

	/**
	 * RGB array data stored as JFIF YCbCr with 4:2:0 chroma subsampling.
	 */
	public static JPEGCodecInfo ycbcr420(final int quality) {

		return new JPEGCodecInfo(quality, ColorSpace.YCBCR, null, new int[][]{{2, 2}, {1, 1}, {1, 1}});
	}

	/**
	 * RGB array data stored as JFIF YCbCr without chroma subsampling.
	 */
	public static JPEGCodecInfo ycbcr444(final int quality) {

		return new JPEGCodecInfo(quality, ColorSpace.YCBCR, null, new int[][]{{1, 1}, {1, 1}, {1, 1}});
	}

	/**
	 * Three channels stored untransformed (Adobe APP14, transform 0).
	 */
	public static JPEGCodecInfo rgb(final int quality) {

		return new JPEGCodecInfo(quality, ColorSpace.RGB);
	}

	public static int[][] defaultSubsampling(final ColorSpace encodedColorSpace) {

		if (encodedColorSpace == null)
			return null;
		switch (encodedColorSpace) {
		case GRAYSCALE:
			return new int[][]{{1, 1}};
		case YCBCR:
			return new int[][]{{2, 2}, {1, 1}, {1, 1}};
		default:
			return new int[][]{{1, 1}, {1, 1}, {1, 1}};
		}
	}

	@Override
	public String getType() {

		return TYPE;
	}

	public int getQuality() {

		return quality;
	}

	public ColorSpace getEncodedColorSpace() {

		return encodedColorSpace;
	}

	/**
	 * @return the configured decoded color space, or the one inferred from the
	 *         encoded color space ({@code grayscale} for {@code grayscale},
	 *         otherwise {@code rgb}) if none is configured
	 */
	public ColorSpace getDecodedColorSpace() {

		if (decodedColorSpace != null)
			return decodedColorSpace;
		return encodedColorSpace == ColorSpace.GRAYSCALE ? ColorSpace.GRAYSCALE : ColorSpace.RGB;
	}

	public int[][] getSubsampling() {

		return subsampling == null ? null : deepCopy(subsampling);
	}

	/**
	 * Checks this configuration against the specification.
	 *
	 * @throws N5Exception
	 *             if the configuration is invalid
	 */
	public void validate() throws N5Exception {

		if (quality < 0 || quality > 100)
			throw new N5Exception("jpeg quality must be in [0, 100], but was " + quality);

		if (encodedColorSpace == null)
			throw new N5Exception("jpeg encoded_color_space is required and must be one of "
					+ "\"grayscale\", \"ycbcr\", \"rgb\"");

		final ColorSpace enc = encodedColorSpace;
		final ColorSpace dec = getDecodedColorSpace();
		final boolean validPair = (enc == ColorSpace.GRAYSCALE && dec == ColorSpace.GRAYSCALE)
				|| (enc == ColorSpace.RGB && dec == ColorSpace.RGB)
				|| (enc == ColorSpace.YCBCR && (dec == ColorSpace.RGB || dec == ColorSpace.YCBCR));
		if (!validPair)
			throw new N5Exception("Invalid jpeg color space combination: encoded_color_space "
					+ enc + " with decoded_color_space " + dec);

		validateSubsampling(enc, subsampling);
	}

	private static void validateSubsampling(final ColorSpace enc, final int[][] subsampling) {

		if (subsampling == null)
			throw new N5Exception("jpeg subsampling is required");

		final int n = enc.numComponents();
		if (subsampling.length != n)
			throw new N5Exception("jpeg subsampling for " + enc + " needs " + n
					+ " component(s), but has " + subsampling.length + ": " + Arrays.deepToString(subsampling));

		int blocksPerMcu = 0;
		for (final int[] hv : subsampling) {
			if (hv == null || hv.length != 2)
				throw new N5Exception("Each jpeg subsampling entry must be a [horizontal, vertical] pair: "
						+ Arrays.deepToString(subsampling));
			for (final int f : hv)
				if (f < 1 || f > 4)
					throw new N5Exception("jpeg subsampling factors must be in [1, 4]: " + Arrays.deepToString(subsampling));
			blocksPerMcu += hv[0] * hv[1];
		}

		switch (enc) {
		case GRAYSCALE:
			if (subsampling[0][0] != 1 || subsampling[0][1] != 1)
				throw new N5Exception("jpeg subsampling for \"grayscale\" must be [[1, 1]]: "
						+ Arrays.deepToString(subsampling));
			break;
		case RGB:
			if (!Arrays.equals(subsampling[0], subsampling[1]) || !Arrays.equals(subsampling[0], subsampling[2]))
				throw new N5Exception("jpeg subsampling for \"rgb\" must not subsample any component: "
						+ Arrays.deepToString(subsampling));
			break;
		case YCBCR:
			final int[] y = subsampling[0];
			final int[] cb = subsampling[1];
			final int[] cr = subsampling[2];
			final boolean supported = Arrays.equals(cb, cr)
					&& y[0] % cb[0] == 0 && y[1] % cb[1] == 0
					&& y[0] / cb[0] <= 2 && y[1] / cb[1] <= 2;
			if (!supported)
				throw new N5Exception("Unsupported jpeg subsampling for \"ycbcr\" (supported schemes are "
						+ "4:4:4, 4:2:2, 4:4:0 and 4:2:0): " + Arrays.deepToString(subsampling));
			break;
		}

		/* ITU-T T.81, B.2.2: at most 10 blocks per MCU in an interleaved scan */
		if (n > 1 && blocksPerMcu > 10)
			throw new N5Exception("jpeg subsampling factors exceed 10 blocks per MCU: "
					+ Arrays.deepToString(subsampling));
	}

	@Override
	public <T> BlockCodec<T> create(final DataType dataType, final int[] blockSize, final DataCodecInfo... codecs) {

		validate();

		if (dataType != DataType.UINT8)
			throw new N5Exception("The jpeg codec supports only uint8 data, but data type is " + dataType);

		if (blockSize == null || (blockSize.length != 2 && blockSize.length != 3))
			throw new N5Exception("The jpeg codec requires 2D (H, W) or 3D (H, W, C) chunks, but the chunk shape is "
					+ chunkShapeString(blockSize) + ". Use reshape or transpose codecs to adapt the chunk shape.");

		final int numChannels = blockSize.length == 2 ? 1 : blockSize[0];
		if (numChannels != 1 && numChannels != 3)
			throw new N5Exception("The jpeg codec supports 1 or 3 channels in the innermost dimension, but the chunk shape is "
					+ chunkShapeString(blockSize) + ". Use reshape or transpose codecs to adapt the chunk shape.");

		final int width = blockSize[blockSize.length - 2];
		final int height = blockSize[blockSize.length - 1];
		if (width < 1 || height < 1 || width > MAX_DIMENSION || height > MAX_DIMENSION)
			throw new N5Exception("jpeg chunk height and width must be in [1, " + MAX_DIMENSION
					+ "], but the chunk shape is " + chunkShapeString(blockSize));

		final ColorSpace enc = getEncodedColorSpace();
		if (numChannels != enc.numComponents())
			throw new N5Exception("jpeg encoded_color_space " + enc + " requires "
					+ enc.numComponents() + " channel(s), but the chunk shape is " + chunkShapeString(blockSize));

		@SuppressWarnings("unchecked")
		final BlockCodec<T> codec = (BlockCodec<T>)new JPEGBlockCodec(
				quality,
				enc,
				getDecodedColorSpace(),
				subsampling,
				blockSize,
				DataCodec.create(codecs));
		return codec;
	}

	/**
	 * @return the n5 (F-order) block size as a zarr (C-order) chunk shape string
	 */
	private static String chunkShapeString(final int[] blockSize) {

		if (blockSize == null)
			return "null";
		final int[] reversed = new int[blockSize.length];
		for (int i = 0; i < blockSize.length; ++i)
			reversed[i] = blockSize[blockSize.length - 1 - i];
		return Arrays.toString(reversed);
	}

	private static int[][] deepCopy(final int[][] a) {

		final int[][] copy = new int[a.length][];
		for (int i = 0; i < a.length; ++i)
			copy[i] = a[i] == null ? null : a[i].clone();
		return copy;
	}

	@Override
	public boolean equals(final Object o) {

		if (this == o)
			return true;
		if (!(o instanceof JPEGCodecInfo))
			return false;
		final JPEGCodecInfo other = (JPEGCodecInfo)o;
		return quality == other.quality
				&& Objects.equals(encodedColorSpace, other.encodedColorSpace)
				&& Objects.equals(decodedColorSpace, other.decodedColorSpace)
				&& Arrays.deepEquals(subsampling, other.subsampling);
	}

	@Override
	public int hashCode() {

		return Objects.hash(quality, encodedColorSpace, decodedColorSpace, Arrays.deepHashCode(subsampling));
	}

	@Override
	public String toString() {

		return "JPEGCodecInfo{quality=" + quality
				+ ", encoded_color_space=" + encodedColorSpace
				+ ", decoded_color_space=" + decodedColorSpace
				+ ", subsampling=" + Arrays.deepToString(subsampling) + "}";
	}
}
