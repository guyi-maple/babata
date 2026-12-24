"""用已对齐的正、侧、俯三张正交轮廓求视觉外壳，单位为米。"""
import json
from pathlib import Path
import sys

import bpy
import bmesh
import numpy as np
from PIL import Image


def build(source, output, height):
    with Image.open(source) as image:
        if not 1 <= height <= 500 or image.width != 3 * image.height or image.height > 2048:
            raise ValueError("expected three square views")
        n = 32
        mask = np.asarray(image.convert("L").resize((3*n, n))) > 127
    front, side, top = np.split(mask, 3, axis=1)
    # 数组轴顺序 z,y,x。正、侧视图的竖直方向由下至上。
    solid = front[::-1, None, :] & side[::-1, :, None] & top[None, :, :]
    if not solid.any():
        raise ValueError("no intersection")
    scale = height / 1000 / (int(np.ptp(np.argwhere(solid)[:, 0])) + 1)
    vertices, faces = [], []
    # 仅生成外露面。后续对不同面产生的重合顶点进行焊接和法线校正。
    for axis in range(3):
        for direction in (-1, 1):
            neighbor = np.roll(solid, -direction, axis=axis)
            np.moveaxis(neighbor, axis, 0)[-1 if direction == 1 else 0] = False
            for cell in np.argwhere(solid & ~neighbor):
                base = len(vertices)
                for u, v in ((0,0),(0,1),(1,1),(1,0)):
                    p = cell.copy()
                    p[axis] += int(direction == 1)
                    p[(axis+1)%3] += u
                    p[(axis+2)%3] += v
                    vertices.append(tuple(p[::-1] * scale))
                faces.append(tuple(range(base, base+4)))
    bpy.ops.wm.read_factory_settings(use_empty=True)
    data = bpy.data.meshes.new("Hull")
    data.from_pydata(vertices, [], faces)
    mesh = bmesh.new()
    mesh.from_mesh(data)
    bmesh.ops.remove_doubles(mesh, verts=list(mesh.verts), dist=1e-8)
    bmesh.ops.recalc_face_normals(mesh, faces=list(mesh.faces))
    bmesh.ops.triangulate(mesh, faces=list(mesh.faces))
    mesh.to_mesh(data)
    mesh.free()
    bpy.context.collection.objects.link(bpy.data.objects.new("Hull", data))
    bpy.ops.export_scene.gltf(filepath=str(output), export_format="GLB")
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.ops.import_scene.gltf(filepath=str(output))
    obj, = [o for o in bpy.context.scene.objects if o.type == "MESH"]
    mesh = bmesh.new()
    mesh.from_mesh(obj.data)
    bmesh.ops.remove_doubles(mesh, verts=list(mesh.verts), dist=1e-8)
    qa = dict(views=3, method="visual-hull", dimensionsMm=[round(d*1000, 3) for d in obj.dimensions],
              volumeMm3=round(mesh.calc_volume(signed=True)*1e9, 3), faces=len(mesh.faces),
              nonManifoldEdges=sum(not e.is_manifold or not e.is_contiguous for e in mesh.edges))
    mesh.free()
    if qa["volumeMm3"] <= 0 or qa["nonManifoldEdges"] or abs(qa["dimensionsMm"][2]-height) > .01:
        qa["failure"] = "MESH_QA_FAILED"
    output.with_name("mesh.json").write_text(json.dumps(qa))
    if "failure" in qa:
        raise ValueError(qa["failure"])


if __name__ == "__main__":
    build(Path(sys.argv[1]), Path(sys.argv[2]), int(sys.argv[3]))
