"""只读取管理员放在当前作业中的两段旁白和字幕，按双联画左右顺序合成。"""
import json
import subprocess
from PIL import Image


def compose(source, folder):
    with Image.open(source) as image:
        if image.width % 2:
            raise ValueError("unequal frames")
        for i in range(2):
            image.crop((i*image.width//2, 0, (i+1)*image.width//2, image.height)).save(folder/f"{i}.png")
    clips = []
    for i in range(2):
        # 固定名称和本地 WAV 解码器，不允许播放列表、URL 或模型指定的路径。
        for suffix in ("wav", "txt"):
            item = folder/f"{i}.{suffix}"
            if item.is_symlink() or not item.is_file() or item.stat().st_size > 4 << 20:
                raise ValueError("invalid material")
        caption = (folder/f"{i}.txt").read_text(encoding="utf8").strip()
        if not caption or len(caption)>120 or "\n" in caption:
            raise ValueError("invalid caption")
        clips.append(f"{i+1}\n00:00:0{2*i},000 --> 00:00:0{2*i+2},000\n{caption}\n")
    (folder/"captions.srt").write_text("\n".join(clips), encoding="utf8")
    args = ["ffmpeg","-nostdin","-v","error","-y"]
    graph = ""
    for i in range(2):
        args.extend(["-loop","1","-framerate","24","-t","2","-i",f"{i}.png","-f","wav","-i",f"{i}.wav"])
        graph += (f"[{2*i}:v]scale=640:360:force_original_aspect_ratio=decrease,"
                  f"pad=640:360:(ow-iw)/2:(oh-ih)/2,setsar=1[v{i}];"
                  f"[{2*i+1}:a]aresample=48000,apad,atrim=duration=2[a{i}];")
    graph += "[v0][a0][v1][a1]concat=n=2:v=1:a=1[v][a]"
    subprocess.run(args + ["-f","srt","-i","captions.srt","-filter_complex",graph,
                   "-map","[v]","-map","[a]","-map","4:s","-c:v","libx264","-pix_fmt","yuv420p",
                   "-threads","2","-c:a","aac","-c:s","mov_text","video.mp4"], cwd=folder, timeout=60, check=True)
    subprocess.run(["ffmpeg","-nostdin","-v","error","-xerror","-i","video.mp4","-f","null","-"],
                   cwd=folder, timeout=30, check=True)
    tracks = json.loads(subprocess.check_output(["ffprobe","-v","error","-show_streams","-of","json","video.mp4"],
                                                cwd=folder, timeout=10))["streams"]
    if ([t["codec_name"] for t in tracks] != ["h264","aac","mov_text"]
            or any(abs(float(t["duration"])-4) > .05 for t in tracks) or int(tracks[0]["nb_frames"]) != 96):
        raise ValueError("media QA failed")
    return dict(shots=2, audio=True, subtitles=True, seconds=4, fps=24, playable=True)
