"""用实际 Blender 和 FFmpeg 回读交付物，测试模式仅替换图像模型。"""
import json
import tempfile
import time
import unittest
import uuid
from pathlib import Path

from worker import save, tick


class RenderTest(unittest.TestCase):
    def test_chain(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            def submit(ref, source=None):
                folder = root / str(uuid.uuid4())
                folder.mkdir()
                save(folder/"request.json", dict(template=ref, text="fixture", targetHeightMm=160,
                                                source=source, deadline=time.time()+240))
                tick(root, demo=True)
                return folder
            image = submit("comfy.image@1")
            movie = submit("video.compose@1", image.name)
            model = submit("blender.model@1", image.name)
            qa = json.loads((model/"qa.json").read_text())
            self.assertTrue(qa["texture"] and qa["uv"] and qa["normals"])
            self.assertEqual(0, qa["nonManifoldEdges"])
            self.assertEqual(160, qa["dimensions"][2])
            self.assertTrue(json.loads((movie/"qa.json").read_text())["playable"])
            before = (movie/"video.mp4").stat().st_mtime_ns
            bad = submit("video.compose@1", str(uuid.uuid4()))
            tick(root, demo=True)
            tick(root, demo=True)
            self.assertFalse(json.loads((bad/"result.json").read_text())["ok"])
            self.assertEqual(before, (movie/"video.mp4").stat().st_mtime_ns)

    def test_comfy_resumes_by_prompt_id(self):
        from io import BytesIO
        from unittest.mock import patch
        from PIL import Image

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            folder = root / str(uuid.uuid4())
            folder.mkdir()
            template = root / "registered.json"
            save(template, {"positive":"6","output":"9","prompt":{"6":{"inputs":{"text":""}}}})
            save(folder/"request.json", dict(template="comfy.image@1",text="blue",deadline=time.time()+240))
            job = str(uuid.uuid4())
            item = {"type":"output","filename":"test.png","subfolder":""}
            image = BytesIO()
            Image.new("RGB",(128,128),"blue").save(image,"PNG")
            image.seek(0)
            def response(data):
                return BytesIO(json.dumps(data).encode())
            with patch("worker.urlopen",side_effect=[response({"prompt_id":job}),response({}),
                       response({job:{"outputs":{"9":{"images":[item]}}}}),image]) as http:
                tick(root,template)
                self.assertFalse((folder/"result.json").exists())
                tick(root,template)
                self.assertEqual(4,http.call_count)
                self.assertEqual("blue",json.loads(http.call_args_list[0].args[0].data)["prompt"]["6"]["inputs"]["text"])
                self.assertEqual(job,json.loads((folder/"qa.json").read_text())["promptId"])
