"""Capture one bounded Halo microphone clip over the existing BLE connection."""
import asyncio
import io
import wave

RATE = 8000
SECONDS = 8
BYTE_COUNT = RATE * SECONDS * 2


async def record(client, tx, execute, replies):
    # Keep each REPL definition short enough for the negotiated BLE transport.
    # The device sends PCM directly from RAM and enforces its own time limit.
    await execute("bfmic={}")
    started = False
    try:
        await execute("bfmic.size=math.min(240,frame.bluetooth.max_length());bfmic.size=bfmic.size-bfmic.size%2")
        await execute("bfmic.read=function(n) return assert(frame.microphone.read(math.min(n,bfmic.size))) end")
        await execute("bfmic.send=function(s) while not pcall(frame.bluetooth.send,s) do assert(frame.time.utc()<bfmic.limit);frame.sleep(0.002) end end")
        await execute("bfmic.step=function(n) local s=bfmic.read(n);if #s>0 then bfmic.send(s) else frame.sleep(0.003) end;return #s end")
        await execute("bfmic.run=function(n) while n>0 do assert(frame.time.utc()<bfmic.limit);n=n-bfmic.step(n) end end")
        await execute(f"bfmic.start=function() frame.microphone.start{{sample_rate={RATE},channels=1,bit_depth=16}};bfmic.run({BYTE_COUNT}) end")
        command = ("bfmic.limit=frame.time.utc()+14;local ok=pcall(bfmic.start);"
                   "frame.microphone.stop();print(ok and 'VOICE_DONE' or 'VOICE_FAILED')")
        started = True
        await client.write_gatt_char(tx, command.encode(), response=True)
        samples = bytearray()
        async with asyncio.timeout(20):
            while True:
                packet = await replies.get()
                if packet.startswith(b"\x01"):
                    samples.extend(packet[1:])
                    if len(samples) > BYTE_COUNT:
                        raise ValueError("Halo returned too much microphone audio.")
                elif packet.strip() == b"VOICE_DONE":
                    break
                else:
                    raise ValueError("Halo microphone capture failed. Check the connection and audio availability.")
        if len(samples) != BYTE_COUNT:
            raise ValueError("Incomplete Halo microphone recording. Record the phrase again.")
        output = io.BytesIO()
        with wave.open(output, "wb") as wav:
            wav.setparams((1, 2, RATE, 0, "NONE", "not compressed"))
            wav.writeframes(samples)
        return output.getvalue()
    finally:
        if client.is_connected:
            try:
                if started:
                    await client.write_gatt_char(tx, b"\x03", response=True)
                    await asyncio.sleep(0.2)
                await execute("bfmic=nil")
            finally:
                if started:
                    await execute("frame.microphone.stop()")
