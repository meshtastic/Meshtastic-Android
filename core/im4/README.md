# `:core:im4`

Decodes im4, the compact image format in `PacketMedia.im4` and `MapLayer.im4`, in common Kotlin with no dependencies. Nothing in the app uses it yet.

`Im4.decode(bytes)` returns `Decoded`, `Invalid` or `Unsupported` and never throws on bad input. `Im4MapBounds.of` places an image on the map from its three stated edges.

Repeats copy figures without reading more bits, so a 20-byte document can ask for billions of them. `DocumentDecoder.kt` limits points, raster pixels and group depth, and rejects documents over a limit as `Invalid`. The reference has none of these limits.

## Checking against the reference

The decoder is ported from the C++ in [jp-bennett/im4](https://github.com/jp-bennett/im4) (MIT, `LICENSE-im4`). `Im4Dump.kt` under `test@jvm` reads and prints what that repo's `im4dump` does, so its `cpp/tools/conformance.mjs` runs against this decoder too: pass it a script that starts `org.meshtastic.core.im4.Im4DumpKt`.
