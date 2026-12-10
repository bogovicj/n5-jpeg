# n5-jpeg

A `jpeg` `BlockCodec` (array-to-bytes codec) for N5 and Zarr v3, implementing the
[zarr-extensions `jpeg` codec specification](https://github.com/konstibob/zarr-extensions/blob/main/codecs/jpeg/README.md).

Each chunk is stored as a baseline JPEG. The codec is lossy and supports only
`uint8` data with chunk shapes `(H, W)`, `(H, W, 1)` (grayscale) and
`(H, W, 3)` (three channels, innermost), in C order.

## Usage

```java
final DatasetAttributes attributes = new DatasetAttributes(
		new long[]{3, 1024, 768},   // n5 (F-order) [C, W, H] for a zarr (768, 1024, 3) array
		new int[]{3, 256, 256},
		DataType.UINT8,
		JPEGCodecInfo.ycbcr420(90));
```

Other factories: `JPEGCodecInfo.grayscale(q)`, `ycbcr444(q)`, `rgb(q)`, or
`new JPEGCodecInfo(quality, encoded, decoded, subsampling)`.

Choose chunk widths and heights as multiples of 16 to avoid padding at block
boundaries for all supported subsampling schemes.

