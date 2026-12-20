# Canonical media asset coverage

**All five protected P0 screens now have canonical photographic media.** Tags,
Search and Material Detail were previously placeholder-backed; their canonical
crops were measured, independently verified against reference pixels, and
promoted in the second media handoff.

## Current coverage

| screen | media-slice contract | slices |
|---|---|---:|
| topics | `topics-media-slices.json` | 6 |
| saved | `saved-media-slices.json` | 6 |
| tags | `tags-media-slices.json` | 3 |
| search | `search-media-slices.json` | 3 |
| material-detail | `material-detail-media-slices.json` | 3 |

All 21 PNGs are persisted under `app/src/main/res/drawable-nodpi/` and
`app/src/harness/res/drawable-nodpi/` and locked in
`media-binary-integrity.json` by byte length, SHA-256 and Git blob SHA-1.

## Measurement rule

Canonical media rectangles are measured from **canonical reference pixels only**.

Production Compose `Box` sizes are never a measurement source. This is not a
style preference — it produced a real error. An earlier coverage note derived a
"next handoff" list from placeholder geometry and stated the Tags media height
as 154px (`77.dp` × 2). Direct inspection of the canonical reference shows the
Tags media band is **191px**. Placeholder geometry and canonical geometry are
independent quantities and one may not stand in for the other.

## Edge convention

The canonical crops are **grid-aligned cells, not tight media bounding boxes**.
This is established by the already-promoted Home slices and must be matched by
every later handoff.

Worked example — canonical `home_good_design` (`x=270`, width 232), median
column deviation from page background across the tile height:

```
col 269    2.0        col 499   12.0
col 270    3.0  <- canonical first column (background)
col 271   27.0        col 500    5.0
col 272   72.0        col 501    2.0  <- canonical last column (background)
```

The crop legitimately opens and closes on background columns: the photograph is
inset within its grid cell. What matters is that **no media lies outside the
crop**. A crop that contains padding is correct; a crop that excludes
photographic content is not.

## Execution order for the first parity loop

Run `REFERENCE -> ACTUAL -> UI TREE -> DIFF` on **Home and Saved first**. They
have the longest-verified media and the most independent corroboration. Tags,
Search and Material Detail may now also be run, but their media is newer and
their macro bounds have had less independent scrutiny.

## Forbidden shortcuts

A parity failure is never to be resolved by:

- lowering SSIM or changed-pixel thresholds;
- masking photographic regions;
- replacing a reference with an implementation screenshot;
- resizing or cropping ACTUAL;
- accepting placeholder colours as canonical.
