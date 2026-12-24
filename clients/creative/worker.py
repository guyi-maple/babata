"""私有创作目录的单机 Worker，模板和服务地址只由管理员配置。"""
import argparse
import fcntl
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import time
from urllib.parse import urlencode
from urllib.request import Request, urlopen
from uuid import UUID

from PIL import Image

Image.MAX_IMAGE_PIXELS = 4096 ** 2
FILES = {"comfy.image@1": "image.png", "video.compose@1": "video.mp4", "blender.model@1": "model.glb",
         "blender.hull@1": "model.glb", "video.montage@1": "video.mp4"}


def save(path, data):
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(data, ensure_ascii=False), encoding="utf8")
    tmp.replace(path)


def comfy(folder, request, template):
    # 仅替换预注册正向提示词节点，不将用户输入解释为图或文件名。
    config = json.loads(template.read_text())
    graph = config["prompt"]
    graph[config["positive"]]["inputs"]["text"] = request["text"]
    endpoint = "http://127.0.0.1:8188/"
    ticket = folder / "prompt.json"
    if not ticket.exists():
        # 提交结果未知时保留标记，避免重启后重复计费。
        with (folder / "submitted").open("x"):
            submit = Request(endpoint + "prompt", json.dumps({"prompt": graph}).encode(),
                             {"Content-Type": "application/json"})
            with urlopen(submit, timeout=10) as result:
                save(ticket, {"id": json.load(result)["prompt_id"]})
    job = str(UUID(json.loads(ticket.read_text())["id"]))
    with urlopen(endpoint + "history/" + job, timeout=10) as history:
        entry = json.load(history).get(job)
    if not entry:
        return None
    item = entry["outputs"][config["output"]]["images"][0]
    if item["type"] != "output":
        raise ValueError("unexpected output")
    query = urlencode({k: item[k] for k in ("filename", "subfolder", "type")})
    with urlopen(endpoint + "view?" + query, timeout=15) as response:
        from io import BytesIO
        with Image.open(BytesIO(response.read(32 << 20))) as image:
            image.convert("RGB").save(folder / "image.png")
            return {"promptId": job, "size": image.size, "template": template.name}


def video(source, folder):
    # 固定单镜头模板，完整解码验证，音轨和字幕均非此模板要求。
    output = folder / "video.mp4"
    subprocess.run(["ffmpeg", "-nostdin", "-loglevel", "error", "-y", "-loop", "1", "-i", str(source),
                    "-vf", "scale=640:360:force_original_aspect_ratio=decrease,pad=640:360:(ow-iw)/2:(oh-ih)/2",
                    "-t", "3", "-r", "24", "-threads", "2", "-c:v", "libx264", "-pix_fmt", "yuv420p",
                    "-movflags", "+faststart", str(output)], check=True, timeout=60)
    subprocess.run(["ffmpeg", "-nostdin", "-v", "error", "-xerror", "-i", str(output), "-f", "null", "-"],
                   check=True, timeout=30)
    streams = json.loads(subprocess.check_output(["ffprobe", "-v", "error", "-show_streams", "-of", "json",
                                                str(output)], timeout=10))["streams"]
    track = streams[0]
    if (track["width"], track["height"], track["r_frame_rate"], float(track["duration"])) != (640,360,"24/1",3):
        raise ValueError("video QA failed")
    return {"width": 640, "height": 360, "fps": 24, "seconds": 3, "playable": True,
            "audio": any(s["codec_type"] == "audio" for s in streams),
            "subtitles": any(s["codec_type"] == "subtitle" for s in streams)}


def process(folder, template=None, demo=False):
    request = json.loads((folder / "request.json").read_text())
    kind = request["template"]
    target = folder / FILES[kind]
    if time.time() >= request["deadline"]:
        raise ValueError("expired")
    if kind == "comfy.image@1":
        if demo:
            # 显式演示模式仅产生测试色卡，不调用真实模型。
            color = hashlib.sha256(request["text"].encode()).digest()
            image = Image.new("RGB", (256, 256), tuple(color[:3]))
            image.paste(tuple(color[3:6]), (48, 48, 208, 208))
            if request["text"] == "fixture-two-shots":
                image = Image.new("RGB", (512, 144), (16, 68, 172))
                image.paste((200, 120, 35), (256, 0, 512, 144))
            if request["text"] == "fixture-three-views":
                image = Image.new("L", (96, 32))
                for x, width in ((0, 20), (32, 12), (64, 20)):
                    image.paste(255, (x+4, 4, x+4+width, 16 if x == 64 else 28))
            image.save(target)
            qa = {"demo": True, "size": image.size}
        else:
            qa = comfy(folder, request, template)
            if qa is None:
                return
    else:
        source = folder.parent / str(UUID(request["source"])) / "image.png"
        if not source.is_file():
            raise ValueError("SOURCE_MISSING")
        if kind == "video.compose@1":
            qa = video(source, folder)
        elif kind == "video.montage@1":
            # 素材由管理员在本作业目录放置。到齐前等待，不消耗失败重试次数。
            if not all((folder/f"{i}.{suffix}").exists() for i in range(2) for suffix in ("wav", "txt")):
                return
            from montage import compose
            qa = compose(source, folder)
        else:
            script = "hull.py" if kind == "blender.hull@1" else "model.py"
            subprocess.run([sys.executable, str(Path(__file__).with_name(script)), str(source),
                            str(target), str(request["targetHeightMm"])], timeout=120, check=True)
            qa = json.loads((folder / "mesh.json").read_text())
        qa["source"] = request["text"]
    if not 0 < target.stat().st_size <= 64 << 20:
        raise ValueError("file limit")
    with target.open("rb") as data:
        sha = hashlib.file_digest(data, "sha256").hexdigest()
    save(folder / "qa.json", dict(qa, bytes=target.stat().st_size, sha256=sha, templateRef=kind))
    save(folder / "result.json", {"ok": True, "sha256": sha})


def tick(root, template=None, demo=False):
    for path in sorted(root.glob("*/request.json")):
        folder = path.parent
        if (folder / "result.json").exists():
            continue
        try:
            process(folder, template, demo)
        except Exception as exc:
            # 只重试当前作业。已持久化的远端 ID 仅轮询，未知提交不重新发送。
            counter = folder / "errors.json"
            count = json.loads(counter.read_text()) + 1 if counter.exists() else 1
            save(counter, count)
            if count >= 3:
                reason = type(exc).__name__
                if (folder / "mesh.json").exists():
                    reason = json.loads((folder / "mesh.json").read_text()).get("failure",reason)
                save(folder / "qa.json", {"failure": reason, "attempts": count})
                save(folder / "result.json", {"ok": False, "failure": reason})


if __name__ == "__main__":
    cli = argparse.ArgumentParser()
    cli.add_argument("root", type=Path)
    mode = cli.add_mutually_exclusive_group(required=True)
    mode.add_argument("--template", type=Path)
    mode.add_argument("--demo", action="store_true")
    args = cli.parse_args()
    os.umask(0o077)
    args.root.mkdir(parents=True, exist_ok=True)
    with (args.root / "worker.lock").open("w") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        while True:
            tick(args.root, args.template, args.demo)
            time.sleep(1)
