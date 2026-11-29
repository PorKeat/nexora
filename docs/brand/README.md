# Nexora Brand Assets

The supplied master artwork is the source of truth for the Nexora mark: an interlocking orange-to-red ribbon "N" glowing on a near-black field.

| File | Dimensions | Use |
|---|---|---|
| `nexora-logo-source.png` | 1536×1024 | Original supplied artwork, unmodified |
| `nexora-logo.png` | 1200×800 | Optimized PNG for README and documentation |
| `nexora-hero.webp` | 1280×853 | Web-optimized hero/brand-panel image (`frontend/public/brand/nexora-hero.webp`) |
| `nexora-mark.png` | 256×256 | Rounded-square app-mark cropped from the source (`frontend/public/brand/nexora-mark.png`, `frontend/app/icon.png`) |

Usage:

- **Logo lockup:** mark + “Nexora” wordmark (`frontend/components/logo.tsx`).
- **Landing hero & auth brand panel:** `BrandHeroImage` with radial edge masking so the artwork blends into dark surfaces; on light surfaces it appears as a dark rounded brand tile.
- **Favicon / app icon:** `frontend/app/icon.png`.
- **Documentation:** `README.md` header and screenshots in `docs/screenshots/`.

Keep the mark uncropped inside its rounded-square tile, do not recolor the emblem, and avoid placing the wordmark on busy backgrounds. All product copy uses the name **Nexora**.
