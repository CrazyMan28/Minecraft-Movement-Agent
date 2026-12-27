"""Tiny generated fixtures exercise each public interchange format."""
from pathlib import Path
import tempfile
import unittest

from nbtlib import File, Compound, String, Int, Short, List, LongArray, ByteArray

import schematics as s


class Imports(unittest.TestCase):
    def read(self, doc, suffix):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder)/("example."+suffix)
            File(doc).save(path, gzipped=True)
            return s.load(path.parent, path.name)

    def test_java(self):
        got = self.read({"palette": List[Compound]([Compound(Name=String("minecraft:oak_log"),
                    Properties=Compound(axis=String("y")))]),
                    "blocks": List[Compound]([Compound(pos=List[Int]([1,2,3]), state=Int(0))])}, "nbt")
        self.assertEqual(got, s.normalize([[1,2,3,"oak_log[axis=y]"]]))

    def test_sponge(self):
        dims = dict(Width=Short(2), Height=Short(1), Length=Short(1))
        palette = Compound({"minecraft:air": Int(0), "minecraft:glass": Int(129)})
        data = ByteArray([0,-127,1])
        for doc in (dict(**dims, Palette=palette, BlockData=data),
                    dict(Schematic=Compound(**dims, Blocks=Compound(Palette=palette, Data=data)))):
            self.assertEqual(self.read(doc, "schem"), s.normalize([[1,0,0,"glass"]]))

    def test_litematic(self):
        # Palette index 4 at bit 63 crosses a long boundary.
        entries = ["air","glass","stone","sand","dirt"]
        region = Compound(Position=Compound(x=Int(2),y=Int(0),z=Int(0)),
            Size=Compound(x=Int(-22),y=Int(1),z=Int(1)),
            BlockStatePalette=List[Compound]([Compound(Name=String(name)) for name in entries]),
            BlockStates=LongArray([1,2]))
        self.assertEqual(self.read(dict(Regions=Compound(part=region)), "litematic"),
                         s.normalize([[-19,0,0,"glass"], [2,0,0,"dirt"]]))

    def test_reject(self):
        with self.assertRaises(ValueError):
            s.normalize([[0,0,0,"glass"], [0,0,0,"stone"]])
        with self.assertRaises(ValueError):
            s.normalize([[0,0,0,"stone{foo:1}"]])
        with self.assertRaises(ValueError):
            s.load(Path("tests"), "../examples/egg-coop.json")
        with self.assertRaises(ValueError):
            list(s.varints([-128]))
        with self.assertRaises(ValueError):
            list(s.grid([0]*3, [2]*3, {0:"air"}, [0]))


if __name__ == "__main__":
    unittest.main()
