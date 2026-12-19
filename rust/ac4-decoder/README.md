# Rova AC-4 decoder (Rust port in progress)

This crate is a **direct Rust port** of the AC-4 implementation added to
[`imjyotiraditya/dmt-ffmpeg`](https://github.com/imjyotiraditya/dmt-ffmpeg),
commit `19bc1d553183df5ff2cfa1ceef9d1a9b8c86d8ae`. That commit identifies the
AC-4 decoder as Paul B. Mahol's Librempeg work. The port therefore remains
GPLv3-or-later; translating C into Rust does not change the licensing lineage.
See [`NOTICE.md`](NOTICE.md) and [`LICENSE`](LICENSE).

## Port status

The current Rust slice implements the bounded, MSB-first bit reader, packet
timing/header parsing, the pre-presentation TOC prefix, legacy version-0/1
presentation and substream-index records, version-2+ presentation/group
records, sequence-counter continuity, a generic VLC prefix-tree decoder, the
SSF granule/header syntax and arithmetic-coder state, plus the ASF section
map, codebook spectral unpacking, scale-factor, and noise-floor entropy
routines. The version-2+ TOC path parses program identifiers, presentation
group references, global group syntax, and channel/object/AJOC substream
metadata. The ASF transform/window geometry parser produces the configuration
consumed by the entropy module, but neither is yet connected to the
presentation/substream parser. The legacy version-0/1 parser follows the
upstream's implemented presentation path; presentation configs 1–5 retain its
FIXME behavior. The optional `0xAC40`/`0xAC41` sync header and TOC parsing follow
`ac4_parse`, `ac4_toc`, `check_sequence`, and the corresponding SSF/ASF
routines in the upstream sources. All 162 static declarations in
`ac4dec_data.h` have also been translated into `src/tables.rs`;
`tools/translate_tables.py` regenerates them from the pinned header and checks
declared dimensions.

**This is not yet an audio decoder.** Remaining work includes the legacy
presentation configurations that the upstream marks FIXME, connecting TOC
substream records and the standalone ASF geometry/entropy modules to audio
payload parsing, the remaining SSF/ASPX/ACPL entropy paths, channel-element
decoding, spectral reconstruction, MDCT/QMF synthesis, PCM output, and Android
playback integration. The current TOC parser is metadata-only; no parsed
substream is decoded to PCM. Do not select this crate for playback or treat it
as AC-4 support yet.

The crate is isolated from `rust/audio-engine` so the GPLv3-derived code is not
silently mixed into the existing PCM DSP crate. Do not link or distribute it
with the app until the GPLv3 and AC-4 patent implications have been reviewed.

## Checks

When a Rust toolchain is available, run:

```sh
cargo test --manifest-path rust/ac4-decoder/Cargo.toml
```

This workspace did not have `rustc` or `cargo` available during this porting
slice, so Rust compilation and tests have not yet been run.
