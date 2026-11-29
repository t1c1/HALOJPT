"""Play bounded macOS speech through Halo's custom 16 kHz PCM characteristic."""
import asyncio
from array import array
import math
from pathlib import Path
import sys
import tempfile
import wave
import glasses

RATE = 16000
AUDIO = glasses.SERVICE.replace("0001-", "0005-")

def condition(pcm):
    """Remove low-frequency rumble and leave 3 dB of peak headroom."""
    samples = array("h")
    samples.frombytes(pcm)
    if sys.byteorder != "little": samples.byteswap()
    decay = math.exp(-2*math.pi*120/RATE)
    previous = output = 0
    peak = 0
    filtered = array("f")
    for value in samples:
        output = decay*(output+value-previous)
        previous = value
        filtered.append(output)
        peak = max(peak,abs(output))
    scale = min(1.0,23170/max(1,peak))
    out = array("h",(round(v*scale) for v in filtered))
    if sys.byteorder != "little": out.byteswap()
    return out.tobytes()

async def counters():
    # Older firmware can play PCM without exposing playback accounting.
    reply = await glasses.lua("local s=frame.speaker.stats and frame.speaker.stats() or {};print(tostring(s.ble_rejected_bytes)..' '..tostring(s.pcm_bytes_failed)..' '..tostring(s.i2s_errors))")
    try:
        values = [int(float(part)) for part in reply.split()]
    except ValueError:
        return None
    return values if len(values) == 3 else None

async def play(text, clarity):
    if not isinstance(text,str) or not 1<=len(text)<=1600: raise ValueError("Choose up to 1600 characters of speech.")
    with tempfile.TemporaryDirectory() as folder:
        path = Path(folder)/"speech.wav"
        proc = await asyncio.create_subprocess_exec("/usr/bin/say","-r","170","--file-format=WAVE",
            "--data-format=LEI16@16000","-o",str(path),"-f","-",stdin=asyncio.subprocess.PIPE)
        await proc.communicate(text.encode())
        if proc.returncode: raise ValueError("Speech synthesis failed.")
        with wave.open(str(path)) as wav:
            if (wav.getframerate(),wav.getsampwidth(),wav.getnchannels())!=(RATE,2,1): raise ValueError("Unexpected speech format.")
            pcm=wav.readframes(wav.getnframes())
    if clarity: pcm=condition(pcm)
    client=glasses.client
    characteristic=client.services.get_characteristic(AUDIO)
    if not characteristic: raise ValueError("Halo audio service unavailable.")
    size=min(480,characteristic.max_write_without_response_size)//2*2
    if size<2: raise ValueError("Invalid audio packet size.")
    raw=await glasses.lua("print(frame.speaker.volume())")
    volume=max(0,min(100,round(float(raw))))
    before = await counters()
    try:
        await glasses.execute(f"frame.speaker.start{{encoder='pcm',sample_rate=16000,channels=1,volume={volume},gain=0}}")
    except Exception as exc:
        raise ValueError(f"Halo speaker start failed: {exc}") from exc
    try:
        start=asyncio.get_running_loop().time()
        for offset in range(0,len(pcm),size):
            await asyncio.sleep(max(0,start+offset/(RATE*2)-.08-asyncio.get_running_loop().time()))
            await client.write_gatt_char(characteristic,pcm[offset:offset+size],response=False)
        await asyncio.sleep(max(0,start+len(pcm)/(RATE*2)+.2-asyncio.get_running_loop().time()))

    finally:
        if client.is_connected:
            try: await glasses.execute("frame.speaker.stop()")
            except Exception as exc: raise ValueError(f"Halo speaker stop failed: {exc}") from exc
    after = await counters()
    result = {"seconds":round(len(pcm)/(RATE*2),1), "volume":volume}
    if before and after:
        result["rejectedBytes"],result["failedBytes"],result["ampErrors"] = [b-a for a,b in zip(before,after)]
    return result
