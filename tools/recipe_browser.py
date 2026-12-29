"""Build the in-game numeric index from the GTNH Recipe Browser 2.9.3 public dataset (Python 3.14+)."""
import base64
from collections import Counter
from compression import zstd
import gzip
from hashlib import sha256
import io
from itertools import accumulate
import json
from pathlib import Path
import struct
from urllib.request import urlopen

DATASET = "2.9.3-v7-ref8e048809b6"
STORE = "https://dacurse.github.io/gtnh-recipe-browser/store/"
MANIFEST_HASH = "143e14967eee85a4213cee768be14521123d0f40f6615f284396eee740f9f47b"
DATA_HASH = "1a9aac58a55ca5d8a024d4a70e6503ad765ca0e012d18bcc246dfba29e4dd143"


def download(name, digest):
    with urlopen(STORE + name, timeout=120) as response:
        data = response.read()
    if sha256(data).hexdigest() != digest:
        raise ValueError("Unexpected dataset: " + name)
    return data


class Page:
    """Columnar pages in the versioned store. Values in goods columns refer to the common dictionary."""

    def __init__(self, data, ids):
        self.inp = io.BytesIO(data)
        self.ids = ids
        length = 0
        for shift in range(0, 32, 7):
            byte, = self.inp.read(1)
            length |= (byte & 127) << shift
            if byte < 128:
                break
        head = json.loads(self.inp.read(length))
        self.rows = self.column(head["root"], head["n"]) if head.get("root") else []
        if self.inp.read(1):
            raise ValueError("Trailing column data")

    def integers(self, spec, n):
        width, delta = spec
        data = self.inp.read(width * n)
        if len(data) != n * width:
            raise ValueError("Truncated column")
        values = [int.from_bytes(data[i:i+width], "little") for i in range(0, len(data), width)]
        return list(accumulate(values)) if delta else values

    def texts(self, spec, n):
        index = self.integers(spec["x"], n) if "x" in spec else None
        count = spec["n"]
        lookup = self.integers(spec["r"][1], count) if "r" in spec else None
        labels = self.inp.read(spec["s"]).decode().split("\0")[:-1]
        tail = io.BytesIO(self.inp.read(spec["h"]))

        def expand(text):
            if text.endswith(("\x02", "\x03")):
                encoded = base64.urlsafe_b64encode(tail.read(16)).decode()
                return text[:-1] + (encoded.rstrip("=") if text[-1] == "\x02" else encoded)
            if len(text) > 1 and text[-2] == "\x01":
                return text[:-2] + tail.read(ord(text[-1]) - 4).hex()
            return text
        values = [expand(labels[i]) for i in (lookup if lookup is not None else range(count))]
        return values if index is None else [values[i] for i in index]

    def column(self, col, n):
        match col["t"]:
            case "constant":
                return [col["v"]] * n
            case "text":
                return self.texts(col["s"], n)
            case "integer":
                values = self.integers(col["i"], n)
                return [-v for v in values] if col.get("negative") else values
            case "goods":
                return [self.ids[i] for i in self.integers(col["i"], n)]
            case "float":
                values = struct.unpack(f'<{col["n"]}d', self.inp.read(col["n"] * 8))
                return [values[i] for i in self.integers(col["i"], n)]
            case "mixed":
                kinds = self.inp.read(n)
                streams = {kind: iter(self.column(child, size)) for kind, size, child in col["p"]}
                return [next(streams[kind]) for kind in kinds]
            case "record":
                variants = self.integers(col["i"], n) if col["i"] else [0] * n
                counts = Counter(variants)
                fields = {}
                for key, child in col["f"]:
                    size = sum(counts[i] for i, keys in enumerate(col["k"]) if key in keys)
                    fields[key] = iter(self.column(child, size))
                return [{key: next(fields[key]) for key in col["k"][i]} for i in variants]
            case "list":
                index = self.integers(col["x"][1], n) if col.get("x") else None
                sizes = self.integers(col["l"], col["x"][0] if index is not None else n)
                data = self.column(col["v"], col["e"]) if col.get("v") else []
                lists = [data[end-size:end] for end, size in zip(accumulate(sizes), sizes)]
                return lists if index is None else [lists[i] for i in index]
            case _:
                raise ValueError(col["t"])


def pages(manifest, blob):
    ids = []
    for spec in manifest["parts"]:
        key = spec["key"]
        if not key.startswith(("ids:", "recipes-")):
            continue
        part = blob[spec["offset"]:spec["offset"] + spec["length"]]
        if sha256(part).hexdigest() != spec["sha256"]:
            raise ValueError(key)
        values = Page(zstd.decompress(part), ids).rows
        if key == "ids:" + DATASET:
            ids = values
        yield key, values



# Only keep numeric bills of materials used by the workshop. In-game recipes decide execution.
MACHINE_RECIPES = {
    "Chemical Reactor", "Large Chemical Reactor", "Distillation Tower", "Distillery", "Oil Cracker",
    "Coke Oven", "Bricked Blast Furnace", "Pyrolyse Oven", "Industrial Coke Oven", "Fermenter", "Brewery",
    "Electrolyzer", "Centrifuge", "Mixer", "Chemical Plant", "Circuit Assembler",
    "Compressor", "Canner", "Wiremill", "Fluid Heater", "Vacuum Freezer", "Electromagnetic Separator",
}


def applicable(station, recipe):
    if station in MACHINE_RECIPES:
        return True
    if any(v["goodsId"].startswith(("i:gregtech:gt.blockmachines:", "i:appliedenergistics2:"))
           for v in recipe["outputs"]):
        return True
    if station in {"Macerator", "Forge Hammer", "Ore Washer", "Sifter", "Thermal Centrifuge", "Chemical Bath"}:
        return any(v["goodsId"].startswith(("i:gregtech:gt.metaitem.03:5", "i:gregtech:gt.blockores", "o:ore",
                                           "o:crushed", "i:gregtech:gt.metaitem.01:"))
                   for v in recipe["inputs"])
    return False


def format_slots(items):
    return "\x1f".join(f'{v["amount"]}/{round(v["probability"]*10000)}/{v["goodsId"]}' for v in items)


def write_index(file, manifest, data):
    from urllib.parse import unquote
    if manifest["manifest"]["datasetId"] != DATASET:
        raise ValueError("Wrong dataset")
    lines = set()
    for key, records in pages(manifest, data):
        if key.startswith("ids:"):
            lines.update(f"F\t{v}" for v in records if v.startswith("f:"))
            continue
        for recipe in records[0]["recipes"]:
            station = unquote(recipe["recipeTypeId"].split(":", 2)[2])
            if not recipe["outputs"] or not recipe["inputs"] or not applicable(station, recipe):
                continue
            props = recipe.get("gt") or {}
            power = props.get("voltage", 0)
            duration = props.get("durationTicks", 0)
            if not all(isinstance(v, int) and 0 <= v <= 2**31-1 for v in [power, duration]):
                continue
            amperage = props.get("amperage", 1)
            fields = [station, str(power), str(amperage), str(duration),
                      format_slots(recipe["inputs"]), format_slots(recipe["outputs"])]
            if any("\t" in field or "\n" in field for field in fields):
                raise ValueError(station)
            lines.add("\t".join(fields))
    file.parent.mkdir(exist_ok=True, parents=True)
    file.write_bytes(gzip.compress((DATASET + "\n" + "\n".join(sorted(lines)) + "\n").encode(), mtime=0))


if __name__ == "__main__":
    target = Path(__file__).resolve().parents[1] / "src/main/resources/assets/gtnhrts/recipes/2.9.3.tsv.gz"
    manifest = json.loads(download(f"{DATASET}.{MANIFEST_HASH[:12]}.json", MANIFEST_HASH))
    write_index(target, manifest, download(manifest["files"][0]["name"], DATA_HASH))
