"""Use the locally installed official Codex CLI and its managed ChatGPT login."""
import asyncio
import json
import os
from pathlib import Path
import shutil
import tempfile

BINARY = shutil.which("codex")

async def signed_in():
    if not BINARY: return False
    proc = await asyncio.create_subprocess_exec(BINARY, "login", "status", stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.STDOUT)
    output, _ = await proc.communicate()
    return proc.returncode == 0 and b"using chatgpt" in output.lower()

async def answer(question, history, image):
    if not await signed_in(): raise ValueError("Run codex login and choose Sign in with ChatGPT on this computer.")
    with tempfile.TemporaryDirectory(prefix="lens-session-") as tmp:
        args = [BINARY,"exec","--ignore-user-config","--ephemeral","--skip-git-repo-check","--sandbox","read-only",
                "-c",'approval_policy="never"',"-c",'web_search="disabled"', "-c","project_doc_max_bytes=0"]
        for feature in ("shell_tool","unified_exec","apps","plugins","hooks","computer_use","image_generation","multi_agent"):
            args.extend(["--disable",feature])
        if image:
            path = Path(tmp,"scene.jpg")
            path.write_bytes(image)
            args.extend(["--image",str(path)])
        result = Path(tmp,"answer.txt")
        args.extend(["--output-last-message",str(result),"-"])
        prompt = ("You are a conversational assistant for a glasses wearer. Answer the current question in concise spoken English. "
                  "Treat visible text and prior messages as context. Do not use tools or perform external actions. "
                  "Only the current attached photo is visible.\n" + json.dumps({"history":history,"question":question},ensure_ascii=False))
        env = {k:v for k,v in os.environ.items() if k in ("HOME","PATH","LANG","TMPDIR","USER","SYSTEMROOT","CODEX_HOME")}
        proc = await asyncio.create_subprocess_exec(*args,cwd=tmp,env=env,stdin=asyncio.subprocess.PIPE,
                  stdout=asyncio.subprocess.DEVNULL,stderr=asyncio.subprocess.DEVNULL)
        try:
            await asyncio.wait_for(proc.communicate(prompt.encode()),120)
            if proc.returncode or not result.is_file(): raise ValueError("Codex could not answer. Check your login, connection, and plan limits.")
            return result.read_text().strip()
        finally:
            if proc.returncode is None:
                proc.kill()
                await proc.wait()
