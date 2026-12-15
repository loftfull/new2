# Inspira visual handoff

## Approved visual sources
`design/approved/00-visual-overview.svg` is the committed overview of the approved UI direction created in the design conversation.

The canonical individual screen references are stored in:

`design/source/insta-codex-designs.zip`

After checkout, unpack them with:

```bash
mkdir -p design/source/unpacked
unzip -o design/source/insta-codex-designs.zip -d design/source/unpacked
```

The archive contains numbered WebP files `01-home-topics.webp` through `17-route-map.webp`. Their semantic mapping and original generated source names are recorded in `product/screen-manifest.json` and `design/SOURCE_ASSET_INVENTORY.md`.

## Fidelity rule
Do not use the contact sheet as permission to invent a generic Material layout. For implementation:
1. identify the screen ID in `product/screen-manifest.json`;
2. inspect the matching numbered WebP from the bundle;
3. preserve the approved hierarchy, content density, component geometry, spacing and interaction model;
4. use `AGENTS.md` when an old screenshot shows navigation that conflicts with the frozen navigation contract.

## Navigation reconciliation
Some earlier generated mockups contain exploratory bottom-navigation variants. Those variants are superseded. The implementation contract is always:

`Темы · Сохранённое · Создать · Поиск`

`Теги` is secondary. `Уведомления` is reached from the app bar.

## Missing state boards
The following screens are not blockers for the Phase 1 shell, but must be frozen before their implementation phase:
- Android Share/import progress — Phase 2
- Settings and Android permissions — Phase 2
- Knowledge fragment editor — Phase 3
- Editable AI note — Phase 4
- Multi-select actions — Phase 5
- Presentation editor — Phase 5

Loading/empty/error states are required during Phase 1 even before a dedicated state board is added; their behavior is defined by the product spec.

## Archive policy
Exploratory duplicates must not be promoted to approved visual references without updating `product/screen-manifest.json` in the same change.
