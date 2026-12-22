"""Turns the downloaded loft model into the one the Quest immersive player shows.

Run from the repository root with Python 3.9+:
    python androidApp/quest3d/adapt_loft.py

Reads assets/ambientes/loft_16_interior.glb ("Loft 16 interior" by dasy444, from Sketchfab, under
the Sketchfab Standard licence: it may be used inside a product but not passed on as a file, so
neither the download nor the model written here belongs in a public repository or release) and
writes androidApp/src/full/assets/quest3d/loft.glb.

What is done to it, and why:
  - It is two and a half times life size, and is brought down to it.
  - It has no wall on one side. One is built there, in the concrete of the others, with a
    television on it facing the long sofa: that is where the player hangs the film. The plant
    on the low table stood between the two, and is taken away.
  - Its sofas are one flat black, in which their shape is lost. They are given a dark cloth and
    the shading a light from above would lay on them.
  - The player expects the screen on the plane z = 0, centred on x = 0, with the audience at
    negative z and the floor at y = 0. The model is turned and moved to fit; where its screen
    and seats end up is in CinemaRoom.kt.
  - The player draws a room with no lighting of its own, and dims it by tinting its
    materials. So a material is reduced to its texture, and its colour goes into the vertices.
"""
import json
import math
import struct
import zlib
from pathlib import Path

REPOSITORY = Path(__file__).resolve().parents[2]
DOWNLOAD = REPOSITORY / "assets" / "ambientes" / "loft_16_interior.glb"
SHIPPED = REPOSITORY / "androidApp" / "src" / "full" / "assets" / "quest3d" / "loft.glb"

FLOAT = 5126
UNSIGNED_SHORT = 5123
ARRAY_BUFFER = 34962
ELEMENT_ARRAY_BUFFER = 34963

# The model as downloaded, in its own units: y is up, the floor is at FLOOR and the open side is
# the plane x = OPEN_SIDE. The long sofa stands against the opposite wall, centred on z = SOFA_CENTER.
LIFE_SIZE = 0.4
FLOOR = 0.24
OPEN_SIDE = 7.47
SOFA_CENTER = -1.2
ROOM_FRONT, ROOM_BACK = -7.47, 6.53
WALL_TOP = 8.85

# The television, in metres, as LOFT in CinemaRoom.kt has it. Its body shows a little round the picture.
SCREEN_WIDTH = 4.0
SCREEN_CENTER_HEIGHT = 1.5
BODY_MARGIN = 0.04
BODY_OFF_THE_WALL = 0.006

# The cloth of the sofas repeats this often, in metres of the room as it will be.
CLOTH_TILE = 0.3


class Model:
    """A .glb taken apart: its JSON, its binary chunk and the bytes of each image."""

    def __init__(self, path):
        data = Path(path).read_bytes()
        magic, _, _ = struct.unpack_from("<4sII", data, 0)
        if magic != b"glTF":
            raise ValueError(f"{path} is not a .glb")
        json_length, _ = struct.unpack_from("<II", data, 12)
        self.document = json.loads(data[20:20 + json_length])
        binary_start = 20 + json_length
        binary_length, _ = struct.unpack_from("<II", data, binary_start)
        self.binary = bytearray(data[binary_start + 8:binary_start + 8 + binary_length])
        self.images = [self._bytes_of_view(image["bufferView"]) for image in self.document.get("images", [])]

    def _bytes_of_view(self, index):
        view = self.document["bufferViews"][index]
        start = view.get("byteOffset", 0)
        return bytes(self.binary[start:start + view["byteLength"]])

    def material_index(self, name):
        return next(i for i, material in enumerate(self.document["materials"]) if material.get("name") == name)

    def add_accessor(self, data, component, kind, count, target, bounds=None):
        """Appends [data] to the binary chunk and returns the index of an accessor over it."""
        self.binary.extend(b"\0" * (-len(self.binary) % 4))
        self.document["bufferViews"].append(
            {"buffer": 0, "byteOffset": len(self.binary), "byteLength": len(data), "target": target},
        )
        self.binary.extend(data)
        accessor = {"bufferView": len(self.document["bufferViews"]) - 1, "componentType": component, "count": count, "type": kind}
        if bounds:
            accessor["min"], accessor["max"] = bounds
        self.document["accessors"].append(accessor)
        return len(self.document["accessors"]) - 1

    def write(self, path):
        document, binary = _packed(self)
        text = json.dumps(document, separators=(",", ":")).encode("utf-8")
        text += b" " * (-len(text) % 4)
        binary += b"\0" * (-len(binary) % 4)
        total = 12 + 8 + len(text) + 8 + len(binary)
        Path(path).parent.mkdir(parents=True, exist_ok=True)
        with open(path, "wb") as glb:
            glb.write(struct.pack("<4sII", b"glTF", 2, total))
            glb.write(struct.pack("<I4s", len(text), b"JSON") + text)
            glb.write(struct.pack("<I4s", len(binary), b"BIN\0") + binary)
        triangles = sum(
            document["accessors"][primitive["indices"]]["count"] // 3
            for mesh in document["meshes"] for primitive in mesh["primitives"]
        )
        print(f"Wrote {path} ({triangles} triangles, {total // 1024} KB)")


def _kept(items, used):
    """The items whose index is in [used], in order, and where each one went."""
    order = sorted(used)
    return [items[index] for index in order], {old: new for new, old in enumerate(order)}


def _packed(model):
    """The document and binary chunk with only what the scene still uses, renumbered."""
    source = model.document
    document = {"asset": {"version": "2.0", "generator": "adapt_loft.py"}}
    if "extras" in source["asset"]:
        # Author, licence and source of the model, as the download carries them.
        document["asset"]["extras"] = source["asset"]["extras"]

    used_nodes = set()
    pending = list(source["scenes"][source.get("scene", 0)]["nodes"])
    while pending:
        index = pending.pop()
        if index not in used_nodes:
            used_nodes.add(index)
            pending.extend(source["nodes"][index].get("children", []))
    nodes, node_map = _kept(source["nodes"], used_nodes)
    nodes = [dict(node) for node in nodes]
    for node in nodes:
        if "children" in node:
            node["children"] = [node_map[child] for child in node["children"]]

    meshes, mesh_map = _kept(source["meshes"], {node["mesh"] for node in nodes if "mesh" in node})
    meshes = [{**mesh, "primitives": [dict(primitive) for primitive in mesh["primitives"]]} for mesh in meshes]
    for node in nodes:
        if "mesh" in node:
            node["mesh"] = mesh_map[node["mesh"]]
    primitives = [primitive for mesh in meshes for primitive in mesh["primitives"]]

    materials, material_map = _kept(source["materials"], {primitive["material"] for primitive in primitives})
    materials = json.loads(json.dumps(materials))
    textured = [m["pbrMetallicRoughness"]["baseColorTexture"] for m in materials if "baseColorTexture" in m["pbrMetallicRoughness"]]
    textures, texture_map = _kept(source["textures"], {info["index"] for info in textured})
    textures = [dict(texture) for texture in textures]
    for info in textured:
        info["index"] = texture_map[info["index"]]
    used_images = sorted({texture["source"] for texture in textures})
    for texture in textures:
        texture["source"] = used_images.index(texture["source"])

    used_accessors = set()
    for primitive in primitives:
        used_accessors.update(primitive["attributes"].values())
        used_accessors.add(primitive["indices"])
    accessors, accessor_map = _kept(source["accessors"], used_accessors)
    accessors = [dict(accessor) for accessor in accessors]
    for primitive in primitives:
        primitive["material"] = material_map[primitive["material"]]
        primitive["indices"] = accessor_map[primitive["indices"]]
        primitive["attributes"] = {name: accessor_map[index] for name, index in primitive["attributes"].items()}

    binary = bytearray()
    views = []

    def add_view(data, extra):
        binary.extend(b"\0" * (-len(binary) % 4))
        views.append({"buffer": 0, "byteOffset": len(binary), "byteLength": len(data), **extra})
        binary.extend(data)
        return len(views) - 1

    view_map = {}
    for accessor in accessors:
        old = accessor["bufferView"]
        if old not in view_map:
            view = source["bufferViews"][old]
            extra = {key: view[key] for key in ("byteStride", "target") if key in view}
            start = view.get("byteOffset", 0)
            view_map[old] = add_view(model.binary[start:start + view["byteLength"]], extra)
        accessor["bufferView"] = view_map[old]
    images = []
    for old in used_images:
        mime = "image/png" if model.images[old][:4] == b"\x89PNG" else "image/jpeg"
        images.append({"bufferView": add_view(model.images[old], {}), "mimeType": mime})

    scene_nodes = [node_map[index] for index in source["scenes"][source.get("scene", 0)]["nodes"]]
    document.update({
        "scene": 0, "scenes": [{"nodes": scene_nodes}], "nodes": nodes, "meshes": meshes,
        "materials": materials, "textures": textures, "images": images, "samplers": source["samplers"],
        "accessors": accessors, "bufferViews": views,
        "buffers": [{"byteLength": len(binary) + (-len(binary) % 4)}],
    })
    return document, binary


def paint_colors_into_vertices(model):
    """
    Moves the colour of every material into the vertices drawn with it. The player tints the
    materials of a room to dim it, which replaces whatever colour a material had of its own.
    """
    document = model.document
    for mesh in document["meshes"]:
        for primitive in mesh["primitives"]:
            pbr = document["materials"][primitive["material"]]["pbrMetallicRoughness"]
            red, green, blue = pbr.get("baseColorFactor", [1.0, 1.0, 1.0, 1.0])[:3]
            if "COLOR_0" in primitive["attributes"] or (red, green, blue) == (1.0, 1.0, 1.0):
                continue
            count = document["accessors"][primitive["attributes"]["POSITION"]]["count"]
            colors = struct.pack("<3f", red, green, blue) * count
            primitive["attributes"]["COLOR_0"] = model.add_accessor(colors, FLOAT, "VEC3", count, ARRAY_BUFFER)
    for material in document["materials"]:
        material["pbrMetallicRoughness"].pop("baseColorFactor", None)


def simplify_materials(model):
    """Reduces every material to a colour and a texture: the maps for a lighting the player does not do are dropped."""
    for index, material in enumerate(model.document["materials"]):
        pbr = material.get("pbrMetallicRoughness", {})
        plain = {"metallicFactor": 0.0, "roughnessFactor": 1.0}
        for key in ("baseColorFactor", "baseColorTexture"):
            if key in pbr:
                plain[key] = pbr[key]
        simple = {"name": material.get("name"), "pbrMetallicRoughness": plain, "doubleSided": True}
        if material.get("alphaMode") in ("BLEND", "MASK"):
            # Leaves, cut out and not blended: blended surfaces are drawn over the film behind them.
            simple.update({"alphaMode": "MASK", "alphaCutoff": 0.5})
        model.document["materials"][index] = simple


def drop_attributes(model, names):
    for mesh in model.document["meshes"]:
        for primitive in mesh["primitives"]:
            for name in names:
                primitive["attributes"].pop(name, None)


def remove_nodes(model, names):
    """Takes these nodes, and whatever hangs on them, out of the scene."""
    nodes = model.document["nodes"]
    doomed = {index for index, node in enumerate(nodes) if node.get("name") in names}
    if len(doomed) != len(names):
        raise ValueError(f"Expected to find {sorted(names)}")
    for node in nodes:
        if "children" in node:
            node["children"] = [child for child in node["children"] if child not in doomed]


def _multiplied(a, b):
    return [sum(a[k * 4 + row] * b[column * 4 + k] for k in range(4)) for column in range(4) for row in range(4)]


def _matrix_of(node):
    if "matrix" in node:
        return node["matrix"]
    tx, ty, tz = node.get("translation", [0, 0, 0])
    x, y, z, w = node.get("rotation", [0, 0, 0, 1])
    sx, sy, sz = node.get("scale", [1, 1, 1])
    return [
        (1 - 2 * (y * y + z * z)) * sx, (2 * (x * y + z * w)) * sx, (2 * (x * z - y * w)) * sx, 0,
        (2 * (x * y - z * w)) * sy, (1 - 2 * (x * x + z * z)) * sy, (2 * (y * z + x * w)) * sy, 0,
        (2 * (x * z + y * w)) * sz, (2 * (y * z - x * w)) * sz, (1 - 2 * (x * x + y * y)) * sz, 0,
        tx, ty, tz, 1,
    ]


def _place_of(model, wanted):
    """Where a node stands in the model as a whole: the product of the matrices down to it."""
    nodes = model.document["nodes"]
    identity = [1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1]

    def search(index, parent):
        place = _multiplied(parent, _matrix_of(nodes[index]))
        if index == wanted:
            return place
        for child in nodes[index].get("children", []):
            found = search(child, place)
            if found:
                return found
        return None

    for root in model.document["scenes"][model.document.get("scene", 0)]["nodes"]:
        found = search(root, identity)
        if found:
            return found
    raise ValueError("The node is not in the scene")


def _floats_of(model, accessor_index, size):
    accessor = model.document["accessors"][accessor_index]
    view = model.document["bufferViews"][accessor["bufferView"]]
    start = view.get("byteOffset", 0) + accessor.get("byteOffset", 0)
    stride = view.get("byteStride", 4 * size)
    return [struct.unpack_from(f"<{size}f", model.binary, start + index * stride) for index in range(accessor["count"])]


def _png(size, shade_at):
    """A square grey PNG, [shade_at](x, y) giving each pixel from 0 to 255."""
    rows = bytearray()
    for y in range(size):
        rows.append(0)
        rows.extend(max(0, min(255, round(shade_at(x, y)))) for x in range(size))

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    header = struct.pack(">IIBBBBB", size, size, 8, 0, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(bytes(rows), 9)) + chunk(b"IEND", b"")


def _cloth():
    """A dark woven cloth: threads crossing over and under, none of them quite the shade of the next."""
    size = 128

    def shade_at(x, y):
        over = math.sin(x * math.pi / 4) * math.sin(y * math.pi / 4)
        thread = ((x // 4 * 7 + y // 4 * 13) * 2654435761 >> 8) % 9
        return 42 + 15 * over + thread

    return _png(size, shade_at)


def upholster(model, material_name):
    """
    Gives whatever is drawn in this material a cloth and a shading of its own. The cloth is laid
    on from the side each surface faces most, which needs no unwrapping of the model; the shading
    is that of a light from above, painted into the vertices as the cinema's light is.
    """
    document = model.document
    model.images.append(_cloth())
    document["textures"].append({"sampler": 0, "source": len(model.images) - 1})
    material = model.material_index(material_name)
    document["materials"][material]["pbrMetallicRoughness"].update(
        {"baseColorFactor": [1.0, 1.0, 1.0, 1.0], "baseColorTexture": {"index": len(document["textures"]) - 1}},
    )
    tile = CLOTH_TILE / LIFE_SIZE
    for node_index, node in enumerate(document["nodes"]):
        if "mesh" not in node:
            continue
        for primitive in document["meshes"][node["mesh"]]["primitives"]:
            if primitive.get("material") != material:
                continue
            place = _place_of(model, node_index)
            coordinates, shades = bytearray(), bytearray()
            positions = _floats_of(model, primitive["attributes"]["POSITION"], 3)
            normals = _floats_of(model, primitive["attributes"]["NORMAL"], 3)
            for (px, py, pz), (nx, ny, nz) in zip(positions, normals):
                x, y, z = (place[i] * px + place[4 + i] * py + place[8 + i] * pz + place[12 + i] for i in range(3))
                facing = [place[i] * nx + place[4 + i] * ny + place[8 + i] * nz for i in range(3)]
                length = math.sqrt(sum(value * value for value in facing)) or 1.0
                facing = [value / length for value in facing]
                most = max(range(3), key=lambda axis: abs(facing[axis]))
                u, v = ((z, y), (x, z), (x, y))[most]
                coordinates += struct.pack("<2f", u / tile, v / tile)
                shade = 0.5 + 0.5 * max(0.0, facing[1])
                shades += struct.pack("<3f", shade, shade, shade)
            count = len(positions)
            primitive["attributes"]["TEXCOORD_0"] = model.add_accessor(bytes(coordinates), FLOAT, "VEC2", count, ARRAY_BUFFER)
            primitive["attributes"]["COLOR_0"] = model.add_accessor(bytes(shades), FLOAT, "VEC3", count, ARRAY_BUFFER)


def add_upright_panel(model, name, material, x, z_from, z_to, y_from, y_to):
    """A flat panel standing on the plane at [x], facing the room, textured once from edge to edge."""
    corners = [(x, y_from, z_from), (x, y_from, z_to), (x, y_to, z_to), (x, y_to, z_from)]
    positions = struct.pack("<12f", *[value for corner in corners for value in corner])
    normals = struct.pack("<12f", *([-1.0, 0.0, 0.0] * 4))
    coordinates = struct.pack("<8f", 0.0, 1.0, 1.0, 1.0, 1.0, 0.0, 0.0, 0.0)
    bounds = ([x, y_from, min(z_from, z_to)], [x, y_to, max(z_from, z_to)])
    primitive = {
        "attributes": {
            "POSITION": model.add_accessor(positions, FLOAT, "VEC3", 4, ARRAY_BUFFER, bounds),
            "NORMAL": model.add_accessor(normals, FLOAT, "VEC3", 4, ARRAY_BUFFER),
            "TEXCOORD_0": model.add_accessor(coordinates, FLOAT, "VEC2", 4, ARRAY_BUFFER),
        },
        "indices": model.add_accessor(struct.pack("<6H", 0, 1, 2, 0, 2, 3), UNSIGNED_SHORT, "SCALAR", 6, ELEMENT_ARRAY_BUFFER),
        "material": material,
        "mode": 4,
    }
    document = model.document
    document["meshes"].append({"name": name, "primitives": [primitive]})
    document["nodes"].append({"name": name, "mesh": len(document["meshes"]) - 1})
    document["scenes"][document.get("scene", 0)]["nodes"].append(len(document["nodes"]) - 1)


def add_missing_wall(model):
    concrete = model.material_index("Material.003")
    add_upright_panel(model, "MissingWall", concrete, OPEN_SIDE, ROOM_FRONT, ROOM_BACK, 0.0, WALL_TOP)


def add_television(model):
    """The body of the television: a dark slab on the new wall, a little larger than the picture."""
    model.document["materials"].append({
        "name": "Television",
        "pbrMetallicRoughness": {"baseColorFactor": [0.01, 0.01, 0.012, 1.0], "metallicFactor": 0.0, "roughnessFactor": 1.0},
        "doubleSided": True,
    })
    half_width = (SCREEN_WIDTH / 2 + BODY_MARGIN) / LIFE_SIZE
    half_height = (SCREEN_WIDTH * 9 / 16 / 2 + BODY_MARGIN) / LIFE_SIZE
    center_height = FLOOR + SCREEN_CENTER_HEIGHT / LIFE_SIZE
    add_upright_panel(
        model, "Television", len(model.document["materials"]) - 1,
        OPEN_SIDE - BODY_OFF_THE_WALL / LIFE_SIZE,
        SOFA_CENTER - half_width, SOFA_CENTER + half_width,
        center_height - half_height, center_height + half_height,
    )


def place_in_scene(model):
    """Hangs the whole model on one node that scales, turns and moves it into the player's scene."""
    scene = model.document["scenes"][model.document.get("scene", 0)]
    s = LIFE_SIZE
    # The model's +x, where the new wall is, becomes the scene's +z; its z runs along the scene's -x.
    matrix = [0, 0, s, 0, 0, s, 0, 0, -s, 0, 0, 0, SOFA_CENTER * s, -FLOOR * s, -OPEN_SIDE * s, 1]
    model.document["nodes"].append({"name": "InPlayerScene", "matrix": matrix, "children": scene["nodes"]})
    scene["nodes"] = [len(model.document["nodes"]) - 1]


if __name__ == "__main__":
    loft = Model(DOWNLOAD)
    simplify_materials(loft)
    # The second set of texture coordinates and the tangents serve maps that are not kept.
    drop_attributes(loft, ["TEXCOORD_1", "TANGENT"])
    # The vase on the low table and the two cards of leaves standing in it.
    remove_nodes(loft, {"Cube.007", "Plane.021", "Plane.022"})
    upholster(loft, "Material.008")
    add_missing_wall(loft)
    add_television(loft)
    paint_colors_into_vertices(loft)
    place_in_scene(loft)
    loft.write(SHIPPED)
