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

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Iterator;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import org.janelia.saalfeldlab.n5.ByteArrayDataBlock;
import org.janelia.saalfeldlab.n5.DataBlock;
import org.janelia.saalfeldlab.n5.N5Exception;
import org.janelia.saalfeldlab.n5.N5Exception.N5IOException;
import org.janelia.saalfeldlab.n5.codec.BlockCodec;
import org.janelia.saalfeldlab.n5.codec.DataCodec;
import org.janelia.saalfeldlab.n5.jpeg.JPEGCodecInfo.ColorSpace;
import org.janelia.saalfeldlab.n5.readdata.ReadData;
import org.w3c.dom.Node;

/**
 * Encodes and decodes {@code uint8} blocks of n5 size {@code [W, H]} or
 * {@code [C, W, H]} (zarr chunk shape {@code (H, W)} or {@code (H, W, C)})
 * as baseline JPEG.
 * <p>
 * The JPEG stream is written and read as a {@link Raster}, for which ImageIO
 * performs no color conversion; all color conversion is done here. This gives
 * exact control over the stored color space: JFIF grayscale, JFIF YCbCr, or
 * untransformed RGB marked with an Adobe APP14 segment (transform 0).
 */
class JPEGBlockCodec implements BlockCodec<byte[]> {

	private static final String NATIVE_FORMAT = "javax_imageio_jpeg_image_1.0";

	/* Adobe APP14 transform values */
	private static final int ADOBE_TRANSFORM_UNKNOWN = 0;
	private static final int ADOBE_TRANSFORM_YCC = 1;

	private final float quality;
	private final ColorSpace encoded;
	private final ColorSpace decoded;
	private final int[][] subsampling;
	private final int[] blockSize;
	private final int width;
	private final int height;
	private final int numChannels;
	private final DataCodec dataCodec;

	JPEGBlockCodec(
			final int quality,
			final ColorSpace encoded,
			final ColorSpace decoded,
			final int[][] subsampling,
			final int[] blockSize,
			final DataCodec dataCodec) {

		this.quality = quality * 0.01f;
		this.encoded = encoded;
		this.decoded = decoded;
		this.subsampling = subsampling;
		this.blockSize = blockSize.clone();
		this.numChannels = blockSize.length == 2 ? 1 : blockSize[0];
		this.width = blockSize[blockSize.length - 2];
		this.height = blockSize[blockSize.length - 1];
		this.dataCodec = dataCodec;
	}

	@Override
	public ReadData encode(final DataBlock<byte[]> dataBlock) throws N5IOException {

		byte[] samples = padToBlockSize(dataBlock);
		if (decoded == ColorSpace.RGB && encoded == ColorSpace.YCBCR)
			samples = JPEGColor.rgbToYCbCr(samples);

		final WritableRaster raster = Raster.createInterleavedRaster(
				new DataBufferByte(samples, samples.length),
				width,
				height,
				width * numChannels,
				numChannels,
				bandOffsets(numChannels),
				null);

		final ImageWriter writer = jpegWriter();
		final ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (final ImageOutputStream ios = new MemoryCacheImageOutputStream(out)) {
			final ImageWriteParam param = writer.getDefaultWriteParam();
			param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
			param.setCompressionQuality(quality);

			writer.setOutput(ios);
			writer.write(null, new IIOImage(raster, null, createMetadata(writer, param)), param);
		} catch (final IOException e) {
			throw new N5IOException("Failed to encode jpeg block", e);
		} finally {
			writer.dispose();
		}

		return dataCodec.encode(ReadData.from(out.toByteArray()));
	}

	@Override
	public DataBlock<byte[]> decode(final ReadData readData, final long[] gridPosition) throws N5IOException {

		final ImageReader reader = jpegReader();
		final Raster raster;
		final ColorSpace streamColorSpace;
		try (final InputStream in = dataCodec.decode(readData).inputStream();
				final ImageInputStream iis = new MemoryCacheImageInputStream(in)) {
			reader.setInput(iis, true, false);
			raster = reader.readRaster(0, null);
			streamColorSpace = streamColorSpace(reader.getImageMetadata(0), raster.getNumBands());
		} catch (final IOException e) {
			throw new N5IOException("Failed to decode jpeg block", e);
		} finally {
			reader.dispose();
		}

		if (raster.getWidth() != width || raster.getHeight() != height || raster.getNumBands() != numChannels)
			throw new N5IOException(String.format(
					"jpeg block has shape (%d, %d, %d), but expected (%d, %d, %d)",
					raster.getHeight(), raster.getWidth(), raster.getNumBands(),
					height, width, numChannels));

		byte[] samples = (byte[])raster.getDataElements(raster.getMinX(), raster.getMinY(), width, height, null);

		if (streamColorSpace == ColorSpace.YCBCR && decoded == ColorSpace.RGB)
			samples = JPEGColor.yCbCrToRgb(samples);
		else if (streamColorSpace != decoded)
			throw new N5IOException("Cannot decode a jpeg stream in color space " + streamColorSpace
					+ " to decoded_color_space " + decoded);

		return new ByteArrayDataBlock(blockSize, gridPosition, samples);
	}

	/**
	 * Returns the block's samples padded to the full block size by repeating
	 * the last row and column. JPEG chunks must have the full chunk shape; the
	 * padding lies outside the array and is discarded on read. Repeating edge
	 * samples avoids the ringing that a constant fill would cause in the last
	 * MCU containing real data.
	 */
	private byte[] padToBlockSize(final DataBlock<byte[]> dataBlock) {

		final byte[] data = dataBlock.getData();
		final int[] size = dataBlock.getSize();
		if (Arrays.equals(size, blockSize)) {
			if (data.length != width * height * numChannels)
				throw new N5Exception("jpeg block data has " + data.length + " elements, but block size "
						+ Arrays.toString(blockSize) + " requires " + width * height * numChannels);
			return data;
		}

		if (size.length != blockSize.length || (size.length == 3 && size[0] != numChannels))
			throw new N5Exception("jpeg block size " + Arrays.toString(size)
					+ " is incompatible with chunk block size " + Arrays.toString(blockSize));

		final int srcWidth = size[size.length - 2];
		final int srcHeight = size[size.length - 1];
		if (srcWidth < 1 || srcHeight < 1 || srcWidth > width || srcHeight > height)
			throw new N5Exception("jpeg block size " + Arrays.toString(size)
					+ " exceeds chunk block size " + Arrays.toString(blockSize));

		final int c = numChannels;
		final byte[] padded = new byte[width * height * c];
		for (int y = 0; y < height; ++y) {
			final int srcRow = Math.min(y, srcHeight - 1) * srcWidth;
			final int dstRow = y * width;
			for (int x = 0; x < width; ++x)
				System.arraycopy(data, (srcRow + Math.min(x, srcWidth - 1)) * c, padded, (dstRow + x) * c, c);
		}
		return padded;
	}

	/**
	 * Builds the stream metadata: JFIF for grayscale and YCbCr, Adobe APP14
	 * with transform 0 and component ids 'R', 'G', 'B' for untransformed RGB,
	 * and the configured sampling factors.
	 */
	private IIOMetadata createMetadata(final ImageWriter writer, final ImageWriteParam param) throws IOException {

		final ImageTypeSpecifier type = ImageTypeSpecifier.createFromBufferedImageType(
				numChannels == 1
						? BufferedImage.TYPE_BYTE_GRAY
						: BufferedImage.TYPE_3BYTE_BGR);
		final IIOMetadata metadata = writer.getDefaultImageMetadata(type, param);
		final IIOMetadataNode root = (IIOMetadataNode)metadata.getAsTree(NATIVE_FORMAT);
		final IIOMetadataNode markerSequence = child(root, "markerSequence");
		final IIOMetadataNode sof = child(markerSequence, "sof");
		final IIOMetadataNode sos = child(markerSequence, "sos");

		final int[] componentIds;
		if (encoded == ColorSpace.RGB) {
			componentIds = new int[]{'R', 'G', 'B'};

			/* no JFIF marker; it would imply YCbCr */
			final IIOMetadataNode variety = child(root, "JPEGvariety");
			while (variety.hasChildNodes())
				variety.removeChild(variety.getFirstChild());

			final IIOMetadataNode adobe = new IIOMetadataNode("app14Adobe");
			adobe.setAttribute("version", "100");
			adobe.setAttribute("flags0", "0");
			adobe.setAttribute("flags1", "0");
			adobe.setAttribute("transform", Integer.toString(ADOBE_TRANSFORM_UNKNOWN));
			markerSequence.insertBefore(adobe, markerSequence.getFirstChild());
		} else {
			componentIds = numChannels == 1 ? new int[]{1} : new int[]{1, 2, 3};
			final IIOMetadataNode existing = optionalChild(markerSequence, "app14Adobe");
			if (existing != null)
				markerSequence.removeChild(existing);
		}

		final IIOMetadataNode[] componentSpecs = children(sof, "componentSpec");
		final IIOMetadataNode[] scanSpecs = children(sos, "scanComponentSpec");
		if (componentSpecs.length != numChannels || scanSpecs.length != numChannels)
			throw new IOException("Unexpected default jpeg metadata for " + numChannels + " channel(s)");

		for (int i = 0; i < numChannels; ++i) {
			componentSpecs[i].setAttribute("componentId", Integer.toString(componentIds[i]));
			componentSpecs[i].setAttribute("HsamplingFactor", Integer.toString(subsampling[i][0]));
			componentSpecs[i].setAttribute("VsamplingFactor", Integer.toString(subsampling[i][1]));
			scanSpecs[i].setAttribute("componentSelector", Integer.toString(componentIds[i]));
		}

		metadata.setFromTree(NATIVE_FORMAT, root);
		return metadata;
	}

	/**
	 * Determines the color space of the samples in a JPEG stream, following
	 * the conventions of libjpeg: an Adobe APP14 segment's transform decides;
	 * otherwise a JFIF segment implies YCbCr; otherwise component ids 'R',
	 * 'G', 'B' imply RGB; otherwise YCbCr.
	 */
	static ColorSpace streamColorSpace(final IIOMetadata metadata, final int numComponents) {

		if (numComponents == 1)
			return ColorSpace.GRAYSCALE;

		final IIOMetadataNode root = (IIOMetadataNode)metadata.getAsTree(NATIVE_FORMAT);
		final IIOMetadataNode markerSequence = optionalChild(root, "markerSequence");
		if (markerSequence != null) {
			final IIOMetadataNode adobe = optionalChild(markerSequence, "app14Adobe");
			if (adobe != null) {
				final int transform = Integer.parseInt(adobe.getAttribute("transform"));
				if (transform == ADOBE_TRANSFORM_UNKNOWN)
					return ColorSpace.RGB;
				if (transform == ADOBE_TRANSFORM_YCC)
					return ColorSpace.YCBCR;
			}
		}

		final IIOMetadataNode variety = optionalChild(root, "JPEGvariety");
		if (variety != null && optionalChild(variety, "app0JFIF") != null)
			return ColorSpace.YCBCR;

		if (markerSequence != null) {
			final IIOMetadataNode sof = optionalChild(markerSequence, "sof");
			if (sof != null) {
				final IIOMetadataNode[] specs = children(sof, "componentSpec");
				if (specs.length == 3
						&& Integer.parseInt(specs[0].getAttribute("componentId")) == 'R'
						&& Integer.parseInt(specs[1].getAttribute("componentId")) == 'G'
						&& Integer.parseInt(specs[2].getAttribute("componentId")) == 'B')
					return ColorSpace.RGB;
			}
		}
		return ColorSpace.YCBCR;
	}

	private static ImageWriter jpegWriter() {

		final Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
		while (writers.hasNext()) {
			final ImageWriter writer = writers.next();
			if (writer.getOriginatingProvider().canEncodeImage(
					ImageTypeSpecifier.createFromBufferedImageType(
							BufferedImage.TYPE_BYTE_GRAY))
					&& writer.getDefaultWriteParam().canWriteCompressed()
					&& writer.canWriteRasters())
				return writer;
			writer.dispose();
		}
		throw new N5Exception("No ImageIO jpeg writer that can write rasters is available");
	}

	private static ImageReader jpegReader() {

		final Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("jpeg");
		while (readers.hasNext()) {
			final ImageReader reader = readers.next();
			if (reader.canReadRaster())
				return reader;
			reader.dispose();
		}
		throw new N5Exception("No ImageIO jpeg reader that can read rasters is available");
	}

	private static int[] bandOffsets(final int numBands) {

		final int[] offsets = new int[numBands];
		for (int i = 0; i < numBands; ++i)
			offsets[i] = i;
		return offsets;
	}

	private static IIOMetadataNode optionalChild(final Node parent, final String name) {

		for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling())
			if (name.equals(n.getNodeName()))
				return (IIOMetadataNode)n;
		return null;
	}

	private static IIOMetadataNode child(final Node parent, final String name) throws IOException {

		final IIOMetadataNode node = optionalChild(parent, name);
		if (node == null)
			throw new IOException("jpeg metadata has no " + name + " node");
		return node;
	}

	private static IIOMetadataNode[] children(final Node parent, final String name) {

		int n = 0;
		for (Node c = parent.getFirstChild(); c != null; c = c.getNextSibling())
			if (name.equals(c.getNodeName()))
				++n;
		final IIOMetadataNode[] nodes = new IIOMetadataNode[n];
		int i = 0;
		for (Node c = parent.getFirstChild(); c != null; c = c.getNextSibling())
			if (name.equals(c.getNodeName()))
				nodes[i++] = (IIOMetadataNode)c;
		return nodes;
	}
}
