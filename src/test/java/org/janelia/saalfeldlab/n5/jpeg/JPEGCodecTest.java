package org.janelia.saalfeldlab.n5.jpeg;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.imageio.ImageIO;

import org.janelia.saalfeldlab.n5.ByteArrayDataBlock;
import org.janelia.saalfeldlab.n5.DataBlock;
import org.janelia.saalfeldlab.n5.DataType;
import org.janelia.saalfeldlab.n5.DatasetAttributes;
import org.janelia.saalfeldlab.n5.GzipCompression;
import org.janelia.saalfeldlab.n5.N5Exception;
import org.janelia.saalfeldlab.n5.N5FSWriter;
import org.janelia.saalfeldlab.n5.N5Writer;
import org.janelia.saalfeldlab.n5.NameConfigAdapter;
import org.janelia.saalfeldlab.n5.codec.BlockCodec;
import org.janelia.saalfeldlab.n5.codec.CodecInfo;
import org.janelia.saalfeldlab.n5.codec.DataCodecInfo;
import org.janelia.saalfeldlab.n5.jpeg.JPEGCodecInfo.ColorSpace;
import org.janelia.saalfeldlab.n5.readdata.ReadData;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

public class JPEGCodecTest {

	private static final int W = 64;
	private static final int H = 48;

	@Rule
	public TemporaryFolder tmp = new TemporaryFolder();

	/* ---------- configuration ---------- */

	@Test
	public void testValidConfigurations() {

		new JPEGCodecInfo(0, ColorSpace.GRAYSCALE);
		new JPEGCodecInfo(100, ColorSpace.GRAYSCALE);
		JPEGCodecInfo.ycbcr420(90);
		JPEGCodecInfo.ycbcr444(90);
		JPEGCodecInfo.rgb(90);
		new JPEGCodecInfo(90, ColorSpace.YCBCR, null, new int[][]{{2, 1}, {1, 1}, {1, 1}}); // 4:2:2
		new JPEGCodecInfo(90, ColorSpace.YCBCR, null, new int[][]{{1, 2}, {1, 1}, {1, 1}}); // 4:4:0
		new JPEGCodecInfo(90, ColorSpace.YCBCR, null, new int[][]{{2, 1}, {2, 1}, {2, 1}}); // 4:4:4, larger MCU
		new JPEGCodecInfo(90, ColorSpace.RGB, null, new int[][]{{2, 1}, {2, 1}, {2, 1}});
		new JPEGCodecInfo(90, ColorSpace.YCBCR, ColorSpace.YCBCR, new int[][]{{2, 2}, {1, 1}, {1, 1}});
		new JPEGCodecInfo(90, ColorSpace.RGB, ColorSpace.RGB, new int[][]{{1, 1}, {1, 1}, {1, 1}});
	}

	@Test
	public void testDecodedColorSpaceInference() {

		assertEquals(ColorSpace.GRAYSCALE, JPEGCodecInfo.grayscale(90).getDecodedColorSpace());
		assertEquals(ColorSpace.RGB, JPEGCodecInfo.ycbcr420(90).getDecodedColorSpace());
		assertEquals(ColorSpace.RGB, JPEGCodecInfo.rgb(90).getDecodedColorSpace());
		assertEquals(ColorSpace.YCBCR, new JPEGCodecInfo(90, ColorSpace.YCBCR, ColorSpace.YCBCR,
				JPEGCodecInfo.defaultSubsampling(ColorSpace.YCBCR)).getDecodedColorSpace());
	}

	@Test
	public void testInvalidConfigurations() {

		final int[][] gray = {{1, 1}};
		final int[][] none3 = {{1, 1}, {1, 1}, {1, 1}};
		final int[][] s420 = {{2, 2}, {1, 1}, {1, 1}};

		assertInvalid(() -> new JPEGCodecInfo(-1, ColorSpace.GRAYSCALE));
		assertInvalid(() -> new JPEGCodecInfo(101, ColorSpace.GRAYSCALE));
		assertInvalid(() -> new JPEGCodecInfo(90, null, null, gray));

		/* invalid encoded/decoded pairs */
		assertInvalid(() -> new JPEGCodecInfo(90, ColorSpace.GRAYSCALE, ColorSpace.RGB, gray));
		assertInvalid(() -> new JPEGCodecInfo(90, ColorSpace.GRAYSCALE, ColorSpace.YCBCR, gray));
		assertInvalid(() -> new JPEGCodecInfo(90, ColorSpace.RGB, ColorSpace.GRAYSCALE, none3));
		assertInvalid(() -> new JPEGCodecInfo(90, ColorSpace.RGB, ColorSpace.YCBCR, none3));
		assertInvalid(() -> new JPEGCodecInfo(90, ColorSpace.YCBCR, ColorSpace.GRAYSCALE, s420));

		/* subsampling */
		assertInvalid(() -> new JPEGCodecInfo(90, ColorSpace.GRAYSCALE, null, null));
		assertInvalid(() -> new JPEGCodecInfo(90, ColorSpace.GRAYSCALE, null, none3));
		assertInvalid(() -> new JPEGCodecInfo(90, ColorSpace.GRAYSCALE, null, new int[][]{{2, 2}}));
		assertInvalid(() -> new JPEGCodecInfo(90, ColorSpace.YCBCR, null, gray));
		assertInvalid(() -> new JPEGCodecInfo(90, ColorSpace.YCBCR, null, new int[][]{{0, 1}, {1, 1}, {1, 1}}));
		assertInvalid(() -> new JPEGCodecInfo(90, ColorSpace.YCBCR, null, new int[][]{{5, 1}, {1, 1}, {1, 1}}));
		assertInvalid(() -> new JPEGCodecInfo(90, ColorSpace.YCBCR, null, new int[][]{{2}, {1, 1}, {1, 1}}));
		assertInvalid(() -> new JPEGCodecInfo(90, ColorSpace.YCBCR, null, new int[][]{{4, 1}, {1, 1}, {1, 1}}));
		assertInvalid(() -> new JPEGCodecInfo(90, ColorSpace.YCBCR, null, new int[][]{{1, 1}, {2, 2}, {2, 2}}));
		assertInvalid(() -> new JPEGCodecInfo(90, ColorSpace.YCBCR, null, new int[][]{{2, 2}, {2, 1}, {1, 1}}));
		/* more than 10 blocks per MCU (ITU-T T.81, B.2.2) */
		assertInvalid(() -> new JPEGCodecInfo(90, ColorSpace.YCBCR, null, new int[][]{{4, 4}, {2, 2}, {2, 2}}));
		assertInvalid(() -> new JPEGCodecInfo(90, ColorSpace.YCBCR, null, new int[][]{{4, 2}, {2, 2}, {2, 2}}));
		assertInvalid(() -> new JPEGCodecInfo(90, ColorSpace.YCBCR, null, new int[][]{{2, 2}, {2, 2}, {2, 2}}));
		assertInvalid(() -> new JPEGCodecInfo(90, ColorSpace.RGB, null, s420));
	}

	@Test
	public void testCreateChecksShapeAndType() {

		final JPEGCodecInfo gray = JPEGCodecInfo.grayscale(90);
		final JPEGCodecInfo color = JPEGCodecInfo.ycbcr420(90);

		assertNotNull(gray.create(DataType.UINT8, new int[]{W, H}));
		assertNotNull(gray.create(DataType.UINT8, new int[]{1, W, H}));
		assertNotNull(color.create(DataType.UINT8, new int[]{3, W, H}));

		for (final DataType t : new DataType[]{DataType.INT8, DataType.UINT16, DataType.FLOAT32})
			assertInvalid(() -> gray.create(t, new int[]{W, H}));

		assertInvalid(() -> gray.create(DataType.UINT8, new int[]{W}));
		assertInvalid(() -> gray.create(DataType.UINT8, new int[]{1, 1, W, H}));
		assertInvalid(() -> color.create(DataType.UINT8, new int[]{2, W, H}));
		assertInvalid(() -> color.create(DataType.UINT8, new int[]{4, W, H}));
		assertInvalid(() -> gray.create(DataType.UINT8, new int[]{3, W, H}));
		assertInvalid(() -> color.create(DataType.UINT8, new int[]{W, H}));
		assertInvalid(() -> color.create(DataType.UINT8, new int[]{1, W, H}));
		assertInvalid(() -> gray.create(DataType.UINT8, new int[]{70000, H}));
	}

	/* ---------- round trips ---------- */

	@Test
	public void testGrayscaleRoundTrip() {

		final byte[] img = smoothImage(1);
		assertRoundTrip(JPEGCodecInfo.grayscale(95), new int[]{W, H}, img, 3);
		assertRoundTrip(JPEGCodecInfo.grayscale(100), new int[]{W, H}, img, 1);
		assertRoundTrip(JPEGCodecInfo.grayscale(95), new int[]{1, W, H}, img, 3);
	}

	@Test
	public void testYCbCrRoundTrip() {

		final byte[] img = smoothImage(3);
		final int[][][] schemes = {
				{{1, 1}, {1, 1}, {1, 1}},
				{{2, 1}, {1, 1}, {1, 1}},
				{{1, 2}, {1, 1}, {1, 1}},
				{{2, 2}, {1, 1}, {1, 1}}};
		for (final int[][] s : schemes) {
			/* chroma subsampling loses some detail of the independently varying test channels */
			final int tolerance = s[0][0] * s[0][1] == 1 ? 6 : 10;
			assertRoundTrip(new JPEGCodecInfo(95, ColorSpace.YCBCR, null, s), new int[]{3, W, H}, img, tolerance);
			assertRoundTrip(new JPEGCodecInfo(95, ColorSpace.YCBCR, ColorSpace.YCBCR, s), new int[]{3, W, H}, img, tolerance);
		}
	}

	@Test
	public void testRgbRoundTrip() {

		assertRoundTrip(JPEGCodecInfo.rgb(95), new int[]{3, W, H}, smoothImage(3), 4);
	}

	@Test
	public void testQualityChangesSize() {

		final byte[] img = noisyImage(1);
		final int[] blockSize = {W, H};
		final long low = encode(JPEGCodecInfo.grayscale(10), blockSize, img).length;
		final long high = encode(JPEGCodecInfo.grayscale(100), blockSize, img).length;
		assertTrue("quality 10 (" + low + " bytes) should be smaller than quality 100 (" + high + " bytes)",
				low < high);
	}

	@Test
	public void testPartialBlockIsPaddedToChunk() {

		final int w = 50, h = 30;
		final byte[] full = smoothImage(3);
		final byte[] part = crop(full, 3, W, w, h);

		final JPEGCodecInfo info = JPEGCodecInfo.ycbcr444(95);
		final BlockCodec<byte[]> codec = info.create(DataType.UINT8, new int[]{3, W, H});
		final ReadData encoded = codec.encode(new ByteArrayDataBlock(new int[]{3, w, h}, new long[]{1, 1, 0}, part));
		final DataBlock<byte[]> decoded = codec.decode(encoded, new long[]{1, 1, 0});

		assertArrayEquals(new int[]{3, W, H}, decoded.getSize());
		assertArrayEquals(new long[]{1, 1, 0}, decoded.getGridPosition());
		assertMaxError(part, crop(decoded.getData(), 3, W, w, h), 6);
	}

	@Test
	public void testWithTrailingBytesCodec() {

		final byte[] img = smoothImage(1);
		final BlockCodec<byte[]> codec = JPEGCodecInfo.grayscale(95)
				.create(DataType.UINT8, new int[]{W, H}, new DataCodecInfo[]{new GzipCompression()});
		final ReadData encoded = codec.encode(new ByteArrayDataBlock(new int[]{W, H}, new long[]{0, 0}, img));
		final byte[] bytes = encoded.allBytes();
		assertEquals("gzip magic", 0x1f, bytes[0] & 0xff);
		assertMaxError(img, codec.decode(ReadData.from(bytes), new long[]{0, 0}).getData(), 3);
	}

	/* ---------- stream contents ---------- */

	@Test
	public void testGrayscaleStream() {

		final JpegStream s = JpegStream.parse(encode(JPEGCodecInfo.grayscale(90), new int[]{W, H}, smoothImage(1)));
		assertTrue(s.jfif);
		assertFalse(s.adobe);
		assertEquals(1, s.componentIds.size());
		assertEquals(0xC0, s.sofMarker);
		assertEquals(W, s.width);
		assertEquals(H, s.height);
	}

	@Test
	public void testYCbCrStreamSamplingFactors() {

		final int[][][] schemes = {
				{{1, 1}, {1, 1}, {1, 1}},
				{{2, 1}, {1, 1}, {1, 1}},
				{{1, 2}, {1, 1}, {1, 1}},
				{{2, 2}, {1, 1}, {1, 1}}};
		for (final int[][] scheme : schemes) {
			final JpegStream s = JpegStream.parse(encode(
					new JPEGCodecInfo(90, ColorSpace.YCBCR, null, scheme), new int[]{3, W, H}, smoothImage(3)));
			assertTrue(s.jfif);
			assertFalse(s.adobe);
			assertEquals(0xC0, s.sofMarker);
			assertEquals(Arrays.asList(1, 2, 3), s.componentIds);
			assertArrayEquals(Arrays.deepToString(scheme), scheme, s.sampling.toArray(new int[0][]));
		}
	}

	@Test
	public void testRgbStream() {

		final JpegStream s = JpegStream.parse(encode(JPEGCodecInfo.rgb(90), new int[]{3, W, H}, smoothImage(3)));
		assertFalse("rgb must not have a JFIF marker", s.jfif);
		assertTrue(s.adobe);
		assertEquals(0, s.adobeTransform);
		assertEquals(Arrays.asList((int)'R', (int)'G', (int)'B'), s.componentIds);
		assertArrayEquals(new int[][]{{1, 1}, {1, 1}, {1, 1}}, s.sampling.toArray(new int[0][]));
	}

	/**
	 * A standard JFIF decoder (ImageIO's {@link BufferedImage} path) must agree
	 * with this codec's decoding to rgb.
	 */
	@Test
	public void testStandardDecoderInterop() throws IOException {

		for (final JPEGCodecInfo info : new JPEGCodecInfo[]{JPEGCodecInfo.ycbcr420(90), JPEGCodecInfo.ycbcr444(90)}) {
			final int[] blockSize = {3, W, H};
			final byte[] jpeg = encode(info, blockSize, smoothImage(3));
			final byte[] ours = info.<byte[]>create(DataType.UINT8, blockSize)
					.decode(ReadData.from(jpeg), new long[3]).getData();

			final BufferedImage bi = ImageIO.read(new ByteArrayInputStream(jpeg));
			assertEquals(W, bi.getWidth());
			assertEquals(H, bi.getHeight());
			final byte[] theirs = new byte[W * H * 3];
			for (int y = 0; y < H; ++y)
				for (int x = 0; x < W; ++x) {
					final int argb = bi.getRGB(x, y);
					final int i = (y * W + x) * 3;
					theirs[i] = (byte)(argb >> 16);
					theirs[i + 1] = (byte)(argb >> 8);
					theirs[i + 2] = (byte)argb;
				}
			assertMaxError(theirs, ours, 1);
		}

		final byte[] gray = encode(JPEGCodecInfo.grayscale(90), new int[]{W, H}, smoothImage(1));
		final BufferedImage bi = ImageIO.read(new ByteArrayInputStream(gray));
		assertEquals(BufferedImage.TYPE_BYTE_GRAY, bi.getType());
	}

	/* ---------- serialization ---------- */

	@Test
	public void testJsonRoundTrip() {

		final Gson gson = gson();

		final JsonObject json = gson.toJsonTree(JPEGCodecInfo.ycbcr420(90), CodecInfo.class).getAsJsonObject();
		assertEquals(JsonParser.parseString(
				"{\"name\":\"jpeg\",\"configuration\":{\"quality\":90,\"encoded_color_space\":\"ycbcr\","
						+ "\"subsampling\":[[2,2],[1,1],[1,1]]}}"),
				JsonParser.parseString(gson.toJson(json)));

		for (final JPEGCodecInfo info : new JPEGCodecInfo[]{
				JPEGCodecInfo.grayscale(95),
				JPEGCodecInfo.ycbcr420(90),
				JPEGCodecInfo.rgb(80),
				new JPEGCodecInfo(70, ColorSpace.YCBCR, ColorSpace.YCBCR, new int[][]{{2, 1}, {1, 1}, {1, 1}})}) {
			final CodecInfo parsed = gson.fromJson(gson.toJson(info, CodecInfo.class), CodecInfo.class);
			assertEquals(info, parsed);
		}
	}

	@Test
	public void testParseSpecExample() {

		final Gson gson = gson();
		final CodecInfo parsed = gson.fromJson(
				"{\"name\": \"jpeg\", \"configuration\": {\"quality\": 90, \"encoded_color_space\": \"ycbcr\", "
						+ "\"decoded_color_space\": \"rgb\", \"subsampling\": [[2, 2], [1, 1], [1, 1]]}}",
				CodecInfo.class);
		final JPEGCodecInfo info = (JPEGCodecInfo)parsed;
		assertEquals(90, info.getQuality());
		assertEquals(ColorSpace.YCBCR, info.getEncodedColorSpace());
		assertEquals(ColorSpace.RGB, info.getDecodedColorSpace());
		assertArrayEquals(new int[][]{{2, 2}, {1, 1}, {1, 1}}, info.getSubsampling());

		/* missing required parameter */
		assertNull(gson.fromJson(
				"{\"name\": \"jpeg\", \"configuration\": {\"quality\": 90, \"subsampling\": [[1, 1]]}}",
				CodecInfo.class));

		/* invalid values are rejected when the codec is created */
		final JPEGCodecInfo invalid = (JPEGCodecInfo)gson.fromJson(
				"{\"name\": \"jpeg\", \"configuration\": {\"quality\": 90, \"encoded_color_space\": \"cmyk\", "
						+ "\"subsampling\": [[1, 1]]}}",
				CodecInfo.class);
		assertInvalid(invalid::validate);
		assertInvalid(() -> invalid.create(DataType.UINT8, new int[]{W, H}));
	}

	/* ---------- N5 integration ---------- */

	@Test
	public void testN5WriteRead() throws IOException {

		final long[] dimensions = {W + 50, H + 30};
		final int[] blockSize = {W, H};
		final DatasetAttributes attributes = new DatasetAttributes(
				dimensions, blockSize, DataType.UINT8, JPEGCodecInfo.grayscale(95));

		try (final N5Writer n5 = new N5FSWriter(tmp.newFolder("test.n5").getAbsolutePath())) {
			n5.createDataset("gray", attributes);

			final byte[] full = smoothImage(1);
			final byte[] edge = crop(full, 1, W, 50, 30);
			n5.writeBlock("gray", attributes, new ByteArrayDataBlock(blockSize, new long[]{0, 0}, full));
			n5.writeBlock("gray", attributes, new ByteArrayDataBlock(new int[]{50, 30}, new long[]{1, 1}, edge));

			final DataBlock<byte[]> a = n5.readBlock("gray", attributes, 0, 0);
			assertMaxError(full, a.getData(), 3);

			final DataBlock<byte[]> b = n5.readBlock("gray", attributes, 1, 1);
			final int[] size = b.getSize();
			final byte[] valid = Arrays.equals(size, blockSize) ? crop(b.getData(), 1, W, 50, 30) : b.getData();
			assertMaxError(edge, valid, 3);
		}
	}

	/* ---------- helpers ---------- */

	private static Gson gson() {

		return new GsonBuilder()
				.registerTypeHierarchyAdapter(CodecInfo.class, NameConfigAdapter.getJsonAdapter(CodecInfo.class))
				.create();
	}

	private static byte[] encode(final JPEGCodecInfo info, final int[] blockSize, final byte[] data) {

		final BlockCodec<byte[]> codec = info.create(DataType.UINT8, blockSize);
		return codec.encode(new ByteArrayDataBlock(blockSize, new long[blockSize.length], data)).allBytes();
	}

	private static void assertRoundTrip(
			final JPEGCodecInfo info,
			final int[] blockSize,
			final byte[] data,
			final int tolerance) {

		final BlockCodec<byte[]> codec = info.create(DataType.UINT8, blockSize);
		final long[] pos = new long[blockSize.length];
		final DataBlock<byte[]> decoded = codec.decode(
				ReadData.from(codec.encode(new ByteArrayDataBlock(blockSize, pos, data)).allBytes()), pos);
		assertArrayEquals(blockSize, decoded.getSize());
		try {
			assertMaxError(data, decoded.getData(), tolerance);
		} catch (final AssertionError e) {
			throw new AssertionError(info + ": " + e.getMessage(), e);
		}
	}

	private static void assertMaxError(final byte[] expected, final byte[] actual, final int tolerance) {

		assertEquals("length", expected.length, actual.length);
		int max = 0;
		for (int i = 0; i < expected.length; ++i)
			max = Math.max(max, Math.abs((expected[i] & 0xff) - (actual[i] & 0xff)));
		assertTrue("max abs error " + max + " > " + tolerance, max <= tolerance);
	}

	private static void assertInvalid(final Runnable r) {

		try {
			r.run();
		} catch (final N5Exception e) {
			return;
		}
		fail("expected N5Exception");
	}

	/**
	 * Smooth, low-frequency test image, interleaved C order (H, W, C), with
	 * each channel varying differently.
	 */
	private static byte[] smoothImage(final int channels) {

		final byte[] img = new byte[W * H * channels];
		for (int y = 0; y < H; ++y)
			for (int x = 0; x < W; ++x)
				for (int c = 0; c < channels; ++c) {
					final double v = 128
							+ 60 * Math.sin(2 * Math.PI * (x + 7 * c) / (W * (1.0 + 0.5 * c)))
							+ 50 * Math.cos(2 * Math.PI * (y - 5 * c) / (H * (1.5 - 0.25 * c)));
					img[(y * W + x) * channels + c] = (byte)Math.max(0, Math.min(255, Math.round(v)));
				}
		return img;
	}

	private static byte[] noisyImage(final int channels) {

		final byte[] img = new byte[W * H * channels];
		new java.util.Random(42).nextBytes(img);
		return img;
	}

	private static byte[] crop(final byte[] src, final int channels, final int srcWidth, final int w, final int h) {

		final byte[] dst = new byte[w * h * channels];
		for (int y = 0; y < h; ++y)
			System.arraycopy(src, y * srcWidth * channels, dst, y * w * channels, w * channels);
		return dst;
	}

	/**
	 * Minimal JPEG marker parser, reading the markers before the first scan.
	 */
	private static class JpegStream {

		boolean jfif;
		boolean adobe;
		int adobeTransform = -1;
		int sofMarker = -1;
		int width, height;
		final List<Integer> componentIds = new ArrayList<>();
		final List<int[]> sampling = new ArrayList<>();

		static JpegStream parse(final byte[] b) {

			final JpegStream s = new JpegStream();
			assertEquals(0xFF, b[0] & 0xff);
			assertEquals(0xD8, b[1] & 0xff);
			int i = 2;
			while (i + 4 <= b.length) {
				assertEquals("marker prefix at " + i, 0xFF, b[i] & 0xff);
				final int marker = b[i + 1] & 0xff;
				final int len = ((b[i + 2] & 0xff) << 8) | (b[i + 3] & 0xff);
				final int p = i + 4;
				if (marker == 0xDA) // SOS
					break;
				if (marker == 0xE0 && new String(b, p, 4).equals("JFIF"))
					s.jfif = true;
				else if (marker == 0xEE && new String(b, p, 5).equals("Adobe")) {
					s.adobe = true;
					s.adobeTransform = b[p + 11] & 0xff;
				} else if (marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
					s.sofMarker = marker;
					s.height = ((b[p + 1] & 0xff) << 8) | (b[p + 2] & 0xff);
					s.width = ((b[p + 3] & 0xff) << 8) | (b[p + 4] & 0xff);
					final int n = b[p + 5] & 0xff;
					for (int c = 0; c < n; ++c) {
						s.componentIds.add(b[p + 6 + 3 * c] & 0xff);
						final int hv = b[p + 7 + 3 * c] & 0xff;
						s.sampling.add(new int[]{hv >> 4, hv & 0x0f});
					}
				}
				i += 2 + len;
			}
			return s;
		}
	}
}
