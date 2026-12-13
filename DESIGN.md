# DetikWar Design Direction

> Design Read: Precision Android flash-sale floating overlay clock and NTP calibration control app for Indonesian ticket and flash-sale buyers, in a high-contrast dark slate tactical instrument style inspired by the user's reference screenshot, dial ENERGY 2 / RHYTHM 2 / MOTION 2.

## Dials
- **ENERGY: 2** (Focused precision timing instrument with one dramatic focal point per surface)
- **RHYTHM: 2** (Asymmetric hierarchy: compact live clock preview stage at top, telemetry strip in middle, target/marker and overlay configuration controls below)
- **MOTION: 2** (60fps+ Choreographer-driven millisecond digits, left-to-right countdown sweep, and toggleable breathing Highlight Reminder glow accelerating from 1.15Hz to 2.55Hz near target)

## Color System (WCAG AA Verified, including 75% Overlay Minimum)
- **Neutral Dark Base**:
  - App Background: `#12151A`
  - Overlay Surface: `#14171D` shifting gently to `#20161A` during breathing Highlight Reminder (Opacity range `75% - 100%`, alpha `191..255`)
  - Control Card Surface: `#1F232A`
  - Secondary Input / Control Surface: `#282D37`
- **Typography & Foreground**:
  - Primary Text / Clock `HH:MM:SS.`: `#FFFFFF` (`7.81:1` even at 75% warm-tint over white, `17.25:1` on dark)
  - Overlay Secondary Text / Ping Indicator: `#E2E8F0` (`6.34:1` at 75% warm-tint over white)
  - Control Secondary Text: `#B8C0CC` (`8.60:1` on `#1F232A`)
  - Timeline Marker Labels: `#CBD5E1` (`5.26:1` at 75% warm-tint over white)
  - Non-Text Track & Borders: `#A5B1C2` (`3.60:1` at 75% warm-tint over white, `7.94:1` on dark)
- **Core Semantic & Deliberate Accent**:
  - Overlay Crimson (`.ms` digit & active countdown progress): `#FF8581` (`3.32:1` >= `3.0:1` large/non-text at 75% warm-tint over white)
  - Highlight Reminder Glow & Control Accent: `#FF5C58`
  - Primary Action Button Background (with `#FFFFFF` text): `#C62828` (`5.62:1`)
  - Synced Indicator (paired with explicit text): `#34D399` (`8.20:1` on `#1F232A`)
  - Syncing Warning (paired with explicit text): `#FBBF24` (`9.44:1` on `#1F232A`)
  - Error Text (normal size): `#FF8A86` (`6.93:1` on `#1F232A`)

## Typography & Sizing
- **Overlay Window**: Compact default `212dp` width (not full-width), 2D-resizable proportionally (`148dp` to `340dp` width + coupled height/text/bar scale) via 2D corner drag handle, pinch-to-zoom gesture, or settings slider.
- **Clock Numerals & Countdown Markers**: `sans-serif-medium` with `tnum` (tabular lining figures) so changing digits stay aligned during 60fps updates.
- **UI Labels & Controls**: Android system sans-serif (`sans-serif`), scaled in `sp` for 200% accessibility zoom support.
