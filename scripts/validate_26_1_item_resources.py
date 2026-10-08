"""检查已注册物品的模型/纹理闭包。传入26.1.2解包客户端的 assets 目录。"""
from pathlib import Path
import argparse
import json
import re

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("vanilla_assets", type=Path)
args = parser.parse_args()
repo = Path(__file__).resolve().parents[1]
assets = repo / "src/main/resources/assets"
java = (repo / "src/main/java/com/wsteam/wandscape/Wandscape.java").read_text()
registered = set(re.findall(r'ITEMS.register\("([a-z_]+)"', java))
registered.discard("element_")
elements = (repo / "src/main/java/com/wsteam/wandscape/content/element/data/ElementType.java").read_text()
registered.update("element_" + element for element in re.findall(r'\b[A-Z]+\("([a-z]+)"', elements))
definitions = assets / "wandscape/items"
actual = {path.stem for path in definitions.glob("*.json")}
assert actual == registered, f"Unexpected definitions: {actual - registered}; missing: {registered - actual}"
visited = set()
missing = set()


def resource(identifier, kind, extension):
    namespace, path = identifier.split(":", 1) if ":" in identifier else ("minecraft", identifier)
    root = assets if namespace == "wandscape" else args.vanilla_assets
    return root / namespace / kind / (path + extension)


def check_model(identifier):
    identifier = identifier if ":" in identifier else "minecraft:" + identifier
    if identifier in visited or identifier in {"minecraft:builtin/generated", "minecraft:builtin/entity"}:
        return
    visited.add(identifier)
    path = resource(identifier, "models", ".json")
    if not path.exists():
        missing.add(str(path))
        return
    model = json.loads(path.read_text())
    if "parent" in model:
        check_model(model["parent"])
    for texture in model.get("textures", {}).values():
        if texture.startswith("#"):
            continue
        path = resource(texture, "textures", ".png")
        if not path.exists():
            missing.add(str(path))


def visit(value):
    if isinstance(value, dict):
        if value.get("type") == "minecraft:model":
            check_model(value["model"])
        for nested in value.values():
            visit(nested)
    elif isinstance(value, list):
        for nested in value:
            visit(nested)


for definition in definitions.glob("*.json"):
    visit(json.loads(definition.read_text()))
assert not missing, "Missing resources:\n" + "\n".join(sorted(missing))
for name in ("magic_compass", "advanced_magic_compass", "ultimate_magic_compass"):
    model = json.loads((definitions / f"{name}.json").read_text())["model"]
    thresholds = [entry["threshold"] for entry in model["entries"]]
    assert model["property"] == "wandscape:colony_compass"
    assert len(thresholds) == 33 and thresholds == sorted(set(thresholds))
    assert thresholds[0] == 0 and thresholds[-1] == 0.984375
print(f"PASS: {len(actual)} registered items, {len(visited)} reachable models, 99 compass thresholds, 0 missing resources")
