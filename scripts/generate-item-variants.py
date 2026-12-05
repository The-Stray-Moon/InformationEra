#!/usr/bin/env python3
"""Slice the item color atlas into per-variant item textures and models.

Atlas layout (128x64, 16x16 tiles, 8 columns x 4 rows):

* columns 0-3: quantum self-trapping memory card (``storage_card``)
* columns 4-7: orbital quantization chip (``path_rule_chip``)

Card variant 0 keeps the existing ``storage_card.png`` texture. The remaining
16 tiles are appended in row-major order, but a tile that is pixel-identical to
the default is not copied again.

Chip variant 0 is the right half's first row, second tile (atlas column 5,
row 0) and replaces ``path_rule_chip.png``. The other 15 tiles are appended in
row-major order.

Usage:
    python scripts/generate-item-variants.py <atlas.png> [--target <target dir>]
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

from PIL import Image

ATLAS_SIZE = (128, 64)
TILE = 16
COLUMNS = 8
ROWS = 4
CARD_DEFAULT_TILE = None
CHIP_DEFAULT_TILE = (5, 0)  # x, y in tiles: right half, first row, second tile

RESOURCES = Path(
    "targets/neoforge-1.21.1/src/main/resources/assets/informationera"
)


def tile(atlas: Image.Image, column: int, row: int) -> Image.Image:
    return atlas.crop((column * TILE, row * TILE, (column + 1) * TILE, (row + 1) * TILE))


def pixel_key(image: Image.Image) -> bytes:
    return image.tobytes()


def write_texture(image: Image.Image, path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path, format="PNG")


def write_model(path: Path, texture: str, overrides: list[tuple[int, str]]) -> None:
    model: dict = {
        "parent": "minecraft:item/generated",
        "textures": {"layer0": f"informationera:item/{texture}"},
    }
    if overrides:
        model["overrides"] = [
            {
                "predicate": {"informationera:variant": float(index)},
                "model": f"informationera:item/{model_name}",
            }
            for index, model_name in overrides
        ]
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(model, indent=2) + "\n", encoding="utf-8")


def write_variant_model(path: Path, texture: str) -> None:
    write_model(path, texture, [])


def clean_variants(directory: Path, stem: str) -> None:
    for path in directory.glob(f"{stem}_*.png"):
        path.unlink()
    for path in directory.glob(f"{stem}_*.json"):
        path.unlink()


def collect(
    atlas: Image.Image,
    columns: range,
    default_key: bytes,
    skip: tuple[int, int] | None = None,
) -> list[tuple[int, int, Image.Image]]:
    result: list[tuple[int, int, Image.Image]] = []
    for row in range(ROWS):
        for column in columns:
            if skip is not None and (column, row) == skip:
                continue
            image = tile(atlas, column, row)
            if pixel_key(image) == default_key:
                print(f"  skip {column},{row}: identical to default")
                continue
            result.append((column, row, image))
    return result


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("atlas", type=Path)
    parser.add_argument("--target", type=Path, default=RESOURCES)
    args = parser.parse_args()

    atlas = Image.open(args.atlas).convert("RGBA")
    if atlas.size != ATLAS_SIZE:
        print(f"atlas must be {ATLAS_SIZE}, got {atlas.size}", file=sys.stderr)
        return 2

    textures = args.target / "textures/item"
    models = args.target / "models/item"
    card_default_path = textures / "storage_card.png"
    chip_default_path = textures / "path_rule_chip.png"
    if not card_default_path.exists():
        print(f"missing existing card default: {card_default_path}", file=sys.stderr)
        return 2

    card_default = Image.open(card_default_path).convert("RGBA")
    card_tiles = collect(atlas, range(0, 4), pixel_key(card_default))
    chip_default = tile(atlas, *CHIP_DEFAULT_TILE)
    chip_tiles = collect(
        atlas, range(4, 8), pixel_key(chip_default), skip=CHIP_DEFAULT_TILE
    )

    clean_variants(textures, "storage_card")
    clean_variants(textures, "path_rule_chip")
    clean_variants(models, "storage_card")
    clean_variants(models, "path_rule_chip")

    card_overrides: list[tuple[int, str]] = []
    for index, (column, row, image) in enumerate(card_tiles, start=1):
        name = f"storage_card_{index}"
        write_texture(image, textures / f"{name}.png")
        write_variant_model(models / f"{name}.json", name)
        card_overrides.append((index, name))
        print(f"card  variant {index:2d}: atlas {column},{row} -> {name}")
    write_model(models / "storage_card.json", "storage_card", card_overrides)

    write_texture(chip_default, chip_default_path)
    chip_overrides: list[tuple[int, str]] = []
    for index, (column, row, image) in enumerate(chip_tiles, start=1):
        name = f"path_rule_chip_{index}"
        write_texture(image, textures / f"{name}.png")
        write_variant_model(models / f"{name}.json", name)
        chip_overrides.append((index, name))
        print(f"chip  variant {index:2d}: atlas {column},{row} -> {name}")
    write_model(models / "path_rule_chip.json", "path_rule_chip", chip_overrides)

    print(f"card variants: {1 + len(card_overrides)} (default + {len(card_overrides)})")
    print(f"chip variants: {1 + len(chip_overrides)} (default + {len(chip_overrides)})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
