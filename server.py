# /// script
# requires-python = ">=3.11"
# dependencies = ["aiohttp>=3.10,<4","bleak>=2,<4"]
# ///
import asyncio
import base64
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import webbrowser
from aiohttp import web, ClientSession, FormData, ClientTimeout
import assistant_access
import glasses
import halo_voice
import speaker

ROOT = Path(__file__).resolve().parent
PORT = 4191
ORIGIN = f"http://127.0.0.1:{PORT}"
TOKEN = secrets.token_urlsafe(32)
radio = asyncio.Lock()
model = asyncio.Lock()

async def page(request):
    name = request.match_info["name"] or "index.html"
    if name not in ("index.html","app.js","pages.js","style.css"): raise web.HTTPNotFound()
    return web.FileResponse(ROOT/name, headers={"Cache-Control":"no-store","X-Content-Type-Options":"nosniff","Referrer-Policy":"no-referrer"})

async def api(request):
    if (request.host != f"127.0.0.1:{PORT}" or request.headers.get("Origin") != ORIGIN
        or not secrets.compare_digest(request.headers.get("X-Lens-Session",""),TOKEN)): raise web.HTTPForbidden()
    try:
        op = request.match_info["op"]
        body = await request.json()
        if not isinstance(body,dict): raise ValueError("Expected a request object.")
        if op=="status":
            result={"signedIn":await assistant_access.signed_in(),"connected":bool(glasses.client and glasses.client.is_connected),"cloudVoice":bool(os.getenv("OPENAI_API_KEY"))}
        elif op=="tap-status":
            result={"tap":glasses.tap,"connected":bool(glasses.client and glasses.client.is_connected)}
        elif op=="ask":
            q=body.get("question"); history=body.get("history",[])
            if not isinstance(q,str) or not 1<=len(q.strip())<=3000: raise ValueError("Enter a question of up to 3000 characters.")
            if not isinstance(history,list) or len(history)>12 or any(not isinstance(turn,dict) or set(turn)!={"question","answer"} or any(not isinstance(v,str) or len(v)>6000 for v in turn.values()) for turn in history):
                raise ValueError("Invalid conversation history.")
            photo=base64.b64decode(body.get("photo",""),validate=True)
            if photo and (len(photo)>2*1024*1024 or not photo.startswith(b"\xff\xd8\xff") or not photo.endswith(b"\xff\xd9")): raise ValueError("Choose a JPEG under 2 MB.")
            if model.locked(): raise ValueError("An answer is in progress.")
            if radio.locked(): raise ValueError("The glasses are busy.")
            async with model, radio, glasses.indicator("process"):
                result={"answer":await assistant_access.answer(q.strip(),history,photo)}
        else:
            if radio.locked(): raise ValueError("The glasses are busy.")
            async with radio:
                if op=="scan": result={"devices":await glasses.scan()}
                elif op=="connect": result={"firmware":await glasses.connect(body.get("id"))}
                elif op=="disconnect": await glasses.disconnect(); result={}
                elif not glasses.client or not glasses.client.is_connected: raise ValueError("Connect your glasses first.")
                elif op=="arm":
                    token=body.get("token")
                    if not isinstance(token,str) or not re.fullmatch(r"[0-9a-f]{32}",token): raise ValueError("Invalid tap token.")
                    await glasses.execute("frame.button.single(function() frame.button.single(nil);print('LENS_TAP:"+token+"') end)")
                    result={}
                elif op=="disarm": await glasses.execute("frame.button.single(nil)"); result={}
                elif op=="photo":
                    async with glasses.indicator("photo"): result={"photo":base64.b64encode(await glasses.photo("HIGH")).decode()}
                elif op=="battery":
                    result={"percent":round(float(await glasses.lua("print(frame.battery_level())")))}
                elif op=="speak":
                    result=await speaker.play(body.get("text"),body.get("clarity") is not False)
                elif op=="idle":
                    await glasses.hud("idle"); result={}
                elif op=="display": await glasses.display(body.get("lines")); result={}
                elif op=="voice":
                    key=os.getenv("OPENAI_API_KEY")
                    cloud = body.get("engine") == "openai"
                    if cloud and not key: raise ValueError("Set your own OPENAI_API_KEY for cloud transcription.")
                    async with glasses.indicator("listen"):
                        audio=await halo_voice.record(glasses.client,glasses.TX,glasses.execute,glasses.replies)
                    async with glasses.indicator("process"):
                        if not cloud:
                            proc = await asyncio.create_subprocess_exec(shutil.which("uv") or "uv", "run","--python","3.12","--locked","--script",str(ROOT/"local_voice.py"),
                                stdin=asyncio.subprocess.PIPE,stdout=asyncio.subprocess.PIPE)
                            try:
                                output, _ = await asyncio.wait_for(proc.communicate(audio),300)
                            finally:
                                if proc.returncode is None:
                                    proc.kill()
                                    await proc.wait()
                            if proc.returncode: raise ValueError("Local transcription failed. Check the launcher for model download or installation errors.")
                            return web.json_response({"text":output.decode().strip()}, headers={"Cache-Control":"no-store"})
                        form=FormData()
                        form.add_field("model","gpt-4o-mini-transcribe")
                        form.add_field("file",audio,filename="question.wav",content_type="audio/wav")
                        async with ClientSession(timeout=ClientTimeout(total=45)) as session:
                            async with session.post("https://api.openai.com/v1/audio/transcriptions",headers={"Authorization":"Bearer "+key},data=form) as response:
                                if response.status!=200: raise ValueError(f"Transcription returned HTTP {response.status}. Check API access and billing.")
                                result={"text":(await response.json())["text"]}
                else: raise web.HTTPNotFound()
        return web.json_response(result,headers={"Cache-Control":"no-store"})
    except web.HTTPException: raise
    except Exception as exc: return web.json_response({"error":str(exc) or "Request timed out."},status=400)

async def launch(app):
    url=ORIGIN+"/#"+TOKEN
    print("Open this private local URL on this computer:",url,flush=True)
    if os.getenv("HALOJPT_NO_BROWSER") != "1": webbrowser.open(url)

async def cleanup(app):
    await glasses.disconnect()

if __name__=="__main__":
    app=web.Application(client_max_size=3*1024*1024)
    app.router.add_post("/api/{op}",api)
    app.router.add_get("/{name:.*}",page)
    app.on_startup.append(launch)
    app.on_cleanup.append(cleanup)
    web.run_app(app,host="127.0.0.1",port=PORT,access_log=None)
