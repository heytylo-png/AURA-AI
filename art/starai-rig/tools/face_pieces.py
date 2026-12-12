"""Makes Starai's face pieces from the painter coat master.

For each job in face_jobs.json: the face crop is sent to OpenAI's image edit with a mask over the
job's regions, so only those areas are repainted. A job may name its own 'source' picture (default:
the jobs file's source). Only the masked area of the result is kept
(with a soft edge) and placed back on the master, so every piece lines up exactly.

Writes, under art/starai-rig/:
  parts/face_<piece>.png         full 1024x1536 canvas, transparent except the repainted patch
  previews/face_preview.png      every piece composited on the face, labelled
  tools/face_run.json            what ran, and any errors

Needs OPENAI_API_KEY. Run from the repo root:  python art/starai-rig/tools/face_pieces.py [piece ...]
"""
import base64
import io
import json
import os
import sys
import time
import urllib.request
import uuid

from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
MODEL = os.environ.get("RIG_IMAGE_MODEL", "gpt-image-2")
QUALITY = os.environ.get("RIG_IMAGE_QUALITY", "medium")
EDIT_SIZE = 1024
FEATHER = 4  # soft edge of each patch, in canvas pixels
MAX_JOBS = 16  # a cap on paid edits per run


def region_mask(size, regions, spec, offset=(0, 0), scale=1.0):
    """White where the regions are, black elsewhere."""
    m = Image.new("L", size, 0)
    d = ImageDraw.Draw(m)
    ox, oy = offset
    for name in regions:
        x0, y0, x1, y1 = spec["regions"][name]["ellipse"]
        d.ellipse([(x0 - ox) * scale, (y0 - oy) * scale, (x1 - ox) * scale, (y1 - oy) * scale], fill=255)
    return m


def multipart(fields, files):
    boundary = uuid.uuid4().hex
    body = io.BytesIO()
    for k, v in fields.items():
        body.write(f"--{boundary}\r\nContent-Disposition: form-data; name=\"{k}\"\r\n\r\n{v}\r\n".encode())
    for k, (name, data, ctype) in files.items():
        body.write(f"--{boundary}\r\nContent-Disposition: form-data; name=\"{k}\"; filename=\"{name}\"\r\n"
                   f"Content-Type: {ctype}\r\n\r\n".encode())
        body.write(data)
        body.write(b"\r\n")
    body.write(f"--{boundary}--\r\n".encode())
    return body.getvalue(), f"multipart/form-data; boundary={boundary}"


def png_bytes(im):
    b = io.BytesIO()
    im.save(b, "PNG")
    return b.getvalue()


def edit(crop_img, mask_img, prompt, key):
    """One OpenAI image edit; returns the edited image at EDIT_SIZE."""
    fields = {"model": MODEL, "prompt": prompt, "n": "1", "size": f"{EDIT_SIZE}x{EDIT_SIZE}", "quality": QUALITY}
    files = {
        "image": ("face.png", png_bytes(crop_img), "image/png"),
        "mask": ("mask.png", png_bytes(mask_img), "image/png"),
    }
    data, ctype = multipart(fields, files)
    req = urllib.request.Request("https://api.openai.com/v1/images/edits", data=data, method="POST",
                                 headers={"Authorization": f"Bearer {key}", "Content-Type": ctype})
    for attempt in range(3):
        try:
            with urllib.request.urlopen(req, timeout=300) as r:
                out = json.load(r)
            return Image.open(io.BytesIO(base64.b64decode(out["data"][0]["b64_json"]))).convert("RGB")
        except urllib.error.HTTPError as e:
            detail = e.read().decode("utf-8", "replace")[:500]
            if e.code in (429, 500, 502, 503) and attempt < 2:
                time.sleep(10 * (attempt + 1))
                continue
            raise RuntimeError(f"HTTP {e.code}: {detail}")


def main():
    key = os.environ.get("OPENAI_API_KEY", "")
    if not key or key == "not-set":
        sys.exit("OPENAI_API_KEY is not set.")
    args = sys.argv[1:]
    jobs_file = "face_jobs.json"
    if len(args) >= 2 and args[0] == "--jobs":
        jobs_file, args = args[1], args[2:]
    spec = json.load(open(os.path.join(ROOT, "tools", jobs_file)))
    stem = jobs_file.replace("_jobs.json", "")
    wanted = set(args)
    jobs = [j for j in spec["jobs"] if not wanted or j["piece"] in wanted][:MAX_JOBS]

    master = Image.open(os.path.join(ROOT, spec["source"])).convert("RGBA")
    cx0, cy0, cx1, cy1 = spec["crop"]
    sources = {}

    def source_for(job):
        """The picture a job edits: the jobs file's source, or the job's own 'source'."""
        path = job.get("source", spec["source"])
        if path not in sources:
            img = Image.open(os.path.join(ROOT, path)).convert("RGBA")
            sources[path] = (img, img.crop((cx0, cy0, cx1, cy1)).convert("RGB").resize((EDIT_SIZE, EDIT_SIZE), Image.LANCZOS))
        return sources[path]

    os.makedirs(os.path.join(ROOT, "parts"), exist_ok=True)
    os.makedirs(os.path.join(ROOT, "previews"), exist_ok=True)
    run = {"model": MODEL, "quality": QUALITY, "pieces": [], "errors": []}

    for job in jobs:
        piece = job["piece"]
        # OpenAI's mask: transparent where it may repaint. Slightly larger than the patch we keep.
        if "mask_file" in job:
            keep = Image.open(os.path.join(ROOT, job["mask_file"])).convert("L")
        else:
            keep = region_mask(master.size, job["regions"], spec)
        grow = keep.filter(ImageFilter.MaxFilter(spec.get("grow", 9)))
        m_big = grow.crop((cx0, cy0, cx1, cy1)).resize((EDIT_SIZE, EDIT_SIZE))
        openai_mask = Image.new("RGBA", (EDIT_SIZE, EDIT_SIZE), (0, 0, 0, 255))
        openai_mask.putalpha(Image.eval(m_big, lambda v: 255 - v))
        prompt = spec["style"] + " " + job["prompt"]
        src_img, crop_big = source_for(job)
        try:
            out = edit(crop_big, openai_mask, prompt, key)
        except Exception as e:  # keep going; report at the end
            run["errors"].append({"piece": piece, "error": str(e)})
            print(f"{piece}: FAILED {e}", flush=True)
            continue
        out_small = out.resize((cx1 - cx0, cy1 - cy0), Image.LANCZOS)
        patch_rgb = Image.new("RGB", master.size)
        patch_rgb.paste(out_small, (cx0, cy0))
        alpha = keep.filter(ImageFilter.GaussianBlur(spec.get("feather", FEATHER)))
        piece_img = patch_rgb.convert("RGBA")
        piece_img.putalpha(alpha)
        rel = job.get("out", f"parts/{stem}_{piece}.png")
        if job.get("full_canvas"):
            # The master with only the masked area replaced: an opaque layer to draw other pieces on.
            full = src_img.copy()
            full.alpha_composite(piece_img)
            piece_img = full
        os.makedirs(os.path.dirname(os.path.join(ROOT, rel)), exist_ok=True)
        piece_img.save(os.path.join(ROOT, rel))
        run["pieces"].append({"piece": piece, "file": rel, "regions": job.get("regions", job.get("mask_file"))})
        print(f"{piece}: ok", flush=True)

    # Preview: the master face, then every piece on it.
    tiles = [("resting (master)", master)]
    shown = [{"piece": j["piece"], "file": j.get("out", f"parts/{stem}_{j['piece']}.png")} for j in spec["jobs"]
             if os.path.exists(os.path.join(ROOT, j.get("out", f"parts/{stem}_{j['piece']}.png")))]
    for p in shown:
        im = master.copy()
        layer = Image.open(os.path.join(ROOT, p["file"])).convert("RGBA")
        im = layer if layer.getextrema()[3][0] == 255 else (im.alpha_composite(layer) or im)
        tiles.append((p["piece"], im))
    tw, th = 300, 300
    cols = 4
    rows = (len(tiles) + cols - 1) // cols
    sheet = Image.new("RGB", (cols * tw, rows * (th + 28)), (40, 40, 46))
    d = ImageDraw.Draw(sheet)
    font = ImageFont.load_default()
    fx0, fy0, fx1, fy1 = spec.get("preview_box", [372, 200, 672, 500])
    for i, (label, im) in enumerate(tiles):
        x, y = (i % cols) * tw, (i // cols) * (th + 28)
        bg = Image.new("RGBA", im.size, (210, 210, 214, 255))
        bg.alpha_composite(im)
        sheet.paste(bg.crop((fx0, fy0, fx1, fy1)).convert("RGB").resize((tw, th)), (x, y + 28))
        d.text((x + 8, y + 8), label, fill=(240, 240, 240), font=font)
    sheet.save(os.path.join(ROOT, "previews", f"{stem}_preview.png"))
    json.dump(run, open(os.path.join(ROOT, "tools", f"{stem}_run.json"), "w"), indent=2)
    if run["errors"]:
        print(f"{len(run['errors'])} piece(s) failed; see tools/face_run.json")


if __name__ == "__main__":
    main()
