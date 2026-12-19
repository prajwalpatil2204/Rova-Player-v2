# Third-party notices

The Rust port in this crate is derived from the AC-4 decoder/parser in
[`imjyotiraditya/dmt-ffmpeg`](https://github.com/imjyotiraditya/dmt-ffmpeg),
revision `19bc1d553183df5ff2cfa1ceef9d1a9b8c86d8ae` (FFmpeg 9.0.1 snapshot):

- `libavcodec/ac4_parser.c`
- `libavcodec/ac4dec.c`
- `libavcodec/ac4dec_data.h`

The upstream commit states that the decoder was written by Paul B. Mahol and
is maintained in Librempeg. The original files carry GNU GPL version 3 or, at
your option, any later version. This Rust translation preserves that licensing
and attribution; it does not claim the original decoder as Rova-authored or
relicense it. The complete GPL text is in [`LICENSE`](LICENSE).

Upstream source: <https://github.com/imjyotiraditya/dmt-ffmpeg/tree/main/libavcodec>
