"""将已授权的图片制成带纹理的浮雕，导出后重新导入并测量实际交付文件。"""
import json
from pathlib import Path
import sys

import bpy
import bmesh
from PIL import Image


def build(source, target, height):
    if not 1 <= height <= 500:
        raise ValueError("size")
    bpy.ops.wm.read_factory_settings(use_empty=True)
    side = 48
    image = Image.open(source)
    gray = image.convert("L").resize((side, side))
    scale = height / 1000
    width = scale * image.width / image.height
    bpy.ops.mesh.primitive_grid_add(x_subdivisions=side-1, y_subdivisions=side-1, size=1)
    obj = bpy.context.object
    for vertex in obj.data.vertices:
        x, y, _ = vertex.co
        pixel = gray.getpixel((round((x+.5)*(side-1)),round((.5-y)*(side-1))))
        vertex.co = (x*width, -pixel/255*scale*.04, y*scale)
    obj.data.update()
    # 复制顶面并将背面压平，保持正面 UV 与恒定外轮廓。
    mesh = bmesh.new()
    mesh.from_mesh(obj.data)
    extruded = bmesh.ops.extrude_face_region(mesh, geom=list(mesh.faces))
    for v in extruded["geom"]:
        if isinstance(v,bmesh.types.BMVert):
            v.co.y = scale*.05
    bmesh.ops.recalc_face_normals(mesh, faces=list(mesh.faces))
    mesh.to_mesh(obj.data)
    mesh.free()
    material = bpy.data.materials.new("Photo")
    material.use_nodes = True
    tex = material.node_tree.nodes.new("ShaderNodeTexImage")
    tex.image = bpy.data.images.load(str(source))
    shader = material.node_tree.nodes.get("Principled BSDF")
    material.node_tree.links.new(tex.outputs["Color"],shader.inputs["Base Color"])
    obj.data.materials.append(material)
    bpy.ops.export_scene.gltf(filepath=str(target),export_format="GLB")
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.ops.import_scene.gltf(filepath=str(target))
    obj, = [item for item in bpy.context.scene.objects if item.type == "MESH"]
    mesh = bmesh.new()
    mesh.from_mesh(obj.data)
    # glTF 在硬边及 UV 接缝拆点，只在测量副本中合并同位置顶点。
    bmesh.ops.remove_doubles(mesh, verts=list(mesh.verts), dist=1e-8)
    remaining = set(mesh.verts)
    components = 0
    while remaining:
        components += 1
        todo = [remaining.pop()]
        while todo:
            vertex = todo.pop()
            for edge in vertex.link_edges:
                other = edge.other_vert(vertex)
                if other in remaining:
                    remaining.remove(other)
                    todo.append(other)
    dims = [round(v*1000,4) for v in obj.dimensions]
    texture = any(n.type == "TEX_IMAGE" and n.image and n.image.size[0] > 0 and n.outputs[0].is_linked
                  for mat in obj.data.materials for n in mat.node_tree.nodes)
    report = dict(tool=bpy.app.version_string, unit="mm", dimensions=dims, targetHeightMm=height,
                  volumeMm3=mesh.calc_volume()*1e9, components=components,
                  nonManifoldEdges=sum(not e.is_manifold for e in mesh.edges), faces=len(mesh.faces),
                  normals=all(e.is_contiguous for e in mesh.edges) and mesh.calc_volume(signed=True)>0,
                  uv=bool(obj.data.uv_layers), texture=texture, printable="未进行打印认证")
    mesh.free()
    if not report["uv"] or not texture:
        report["failure"] = "UV_OR_COLOR_LOSS"
    elif components!=1 or report["nonManifoldEdges"] or not report["normals"] or abs(dims[2]-height)>.01:
        report["failure"] = "MESH_QA_FAILED"
    target.with_name("mesh.json").write_text(json.dumps(report))
    if "failure" in report:
        raise ValueError(report["failure"])


if __name__ == "__main__":
    build(Path(sys.argv[1]), Path(sys.argv[2]), int(sys.argv[3]))
