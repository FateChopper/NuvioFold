# AI upscaling

NUVIO can sharpen video below the screen's resolution with small neural networks that run on the device's GPU. Nothing is sent anywhere. It is off until someone turns it on in **Settings → Playback → Video → AI upscaling**.

`android/ai-upscaling.patch` adds it to the app. It is applied last by `android/prepare-nuvio.py`.

## Models

All five double the picture. They are mpv user shaders, so libmpv loads the files directly; the app translates the same files to GLSL ES for ExoPlayer.

| File | Used for | GPU memory per video pixel | Licence | Source |
| --- | --- | --- | --- | --- |
| `FSRCNNX_x2_16-0-4-1` | Film, best | 208 bytes | LGPL-3.0-or-later | igv/FSRCNN-TensorFlow |
| `FSRCNNX_x2_8-0-4-1` | Film, lighter | 128 bytes | LGPL-3.0-or-later | igv/FSRCNN-TensorFlow |
| `ArtCNN_C4F16` | Anime, best | 144 bytes | MIT | Artoriuz/ArtCNN `0837e53` |
| `Anime4K_Upscale_CNN_x2_M` | Anime, lighter | 120 bytes | MIT | bloc97/Anime4K `7684e95` |
| `Anime4K_Upscale_CNN_x2_S` | Lightest, both | 72 bytes | MIT | bloc97/Anime4K `7684e95` |

The three licences allow use in this GPL-3.0 app. Each file keeps its own notice, and the app lists them under **Licenses & attributions**.

ArtCNN is published as compute shaders. mpv did not run those on OpenGL ES or desktop OpenGL here, and macOS has no OpenGL compute at all. `tools/prepare_upscaling_models.py` rewrites them as fragment shaders with the same weights. The output is identical away from the picture's outer edge, where the padding differs.

## Rules every player follows

1. **HDR and Dolby Vision** are never upscaled. The models learned from SDR.
2. **Protected video** (Widevine on a TV) can't be upscaled: the app is not allowed to read its frames. Tunneled playback and external players bypass the app's GPU step as well.
3. **Upscale only when it shows.** The picture must be stretched by more than 1.3×. A 1080p film on a 2160-pixel-wide fold screen is left alone; the same film on a 4K TV is upscaled.
4. **Choose by measured speed.** Every model is timed once on the device. The best one that fits the setting's share of a frame's time is used: Battery saver 15%, Balanced 35%, Best picture 60%.
5. **Memory.** A model may use at most 1/24 of the device's RAM.
6. **Step down.** Two spells of 12 or more dropped frames within five seconds bring a lighter model, then none.
7. **Rest.** Upscaling stops for the rest of the video when battery saver is on or Android reports severe heat.
8. **Stream info** says which model runs, or why none does.

On ExoPlayer, live channels are left alone too, because ExoPlayer accepts video effects only before it opens the stream, and a second start would slow down channel changes. All other video starts without the GPU step, so titles that aren't upscaled keep the direct path to the screen.

## TV and desktop apps

The Rust apps in `rust/crates/max` use the same five files and the setting under **Settings → AI upscaling**.

- **Android TV** follows all the rules above. When it upscales, it also gives the video a surface of the TV's real size, because Android often draws apps at 1080p on a 4K TV.
- **macOS, Linux and Windows** start with the lightest model, time a frame about twice a second, and move to the best model that fits the same share of a frame. The limits on memory and heat (rules 5 and 7) don't apply there, and dropped frames are replaced by the measured time (rule 6). Those apps have no Stream info.

## What was measured

Sharpness against the original picture, after halving it and doubling it again. Higher is better. The compressed column is closer to streaming.

| | 23 photos and film-like images, PSNR | Same, after x264 crf 20 |
| --- | --- | --- |
| Plain (bilinear) scaling | 29.28 dB | 28.26 dB |
| Lanczos scaling | 30.78 dB | 29.11 dB |
| Anime4K S | 31.21 dB | 29.34 dB |
| Anime4K M | 31.45 dB | 29.48 dB |
| ArtCNN | 31.68 dB | 29.45 dB |
| FSRCNNX 8 | 31.89 dB | 29.49 dB |
| FSRCNNX 16 | 32.13 dB | 29.57 dB |

This ran on a software GPU, so it says nothing about speed. Speed, heat and battery still have to be checked on real devices.
