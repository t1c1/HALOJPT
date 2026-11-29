"""Local Bluetooth transport for Brilliant Labs Halo."""
import asyncio
import json
from pathlib import Path
from contextlib import asynccontextmanager
import sys
from bleak import BleakClient, BleakScanner
import halo_voice

SERVICE = "7a230001-5475-a6a4-654c-8431f6ad49c4"
TX = SERVICE.replace("0001-", "0002-")
RX = SERVICE.replace("0001-", "0003-")
client = None
replies = asyncio.Queue()
devices = {}
tap = ""

def receive(_, data):
    global tap
    packet = bytes(data)
    if packet.startswith(b"LENS_TAP:"):
        tap = packet.strip()[9:].decode("ascii", errors="ignore")
    else: replies.put_nowait(packet)

async def scan():
    # macOS can hold a peripheral connection while the device stops advertising.
    scanner = BleakScanner()
    async with scanner:
        await asyncio.sleep(6)
        found = scanner.discovered_devices_and_advertisement_data.copy()
        devices.clear()
        if sys.platform == "darwin":
            from CoreBluetooth import CBUUID
            from bleak.backends.device import BLEDevice
            manager = scanner._backend._manager
            for peripheral in manager.central_manager.retrieveConnectedPeripheralsWithServices_([CBUUID.UUIDWithString_(SERVICE)]):
                key = str(peripheral.identifier().UUIDString())
                name = peripheral.name() or "Halo"
                devices[key] = (BLEDevice(key, name, (peripheral, manager)), name)
    for key, (device, adv) in found.items():
        name = adv.local_name or device.name or ""
        if name.lower().startswith("halo") or SERVICE in (adv.service_uuids or []):
            devices[key] = (device, name or "Halo")
    return [{"id": key, "name": value[1]} for key, value in devices.items()]

async def connect(key):
    global client
    if key not in devices: raise ValueError("Scan and choose your glasses first.")
    if client and client.is_connected: await disconnect()
    link = BleakClient(devices[key][0], timeout=12)
    try:
        await link.connect()
        await link.start_notify(RX, receive)
        await link.write_gatt_char(TX, b"\x03", response=True)
        await asyncio.sleep(.25)
        client = link
        version = await lua("print(frame.FIRMWARE_VERSION)")
        for command in json.loads((Path(__file__).parent/"shared/hud.json").read_text()):
            await execute(command)
        await hud("idle")
        return version
    except BaseException:
        await link.disconnect()
        client = None
        raise

async def disconnect():
    global client
    try:
        if client and client.is_connected:
            try: await client.write_gatt_char(TX, b"\x04", response=True)
            finally: await client.disconnect()
    finally: client = None

async def lua(command):
    while not replies.empty():
        replies.get_nowait()
    await client.write_gatt_char(TX, command.encode(), response=True)
    async with asyncio.timeout(6):
        while True:
            reply = (await replies.get()).decode().strip()
            if reply:
                return reply


async def execute(command):
    reply = await lua(command + ";print('OK')")
    if reply != "OK":
        raise ValueError(reply or "Glasses did not acknowledge the command.")


async def photo(quality):
    if quality not in ("LOW", "MEDIUM", "HIGH", "VERY_HIGH"):
        raise ValueError("Unknown photo quality")
    await execute("frame.camera.power_save(false)")
    try:
        await asyncio.sleep(1.5)
        await execute(f"frame.camera.capture{{resolution=640,quality='{quality}'}}")
        async with asyncio.timeout(10):
            while await lua("print(frame.camera.image_ready())") != "true":
                await asyncio.sleep(.1)
        length = min(200, (int(float(await lua("print(frame.bluetooth.max_length())"))) - 4) // 2)
        if length < 1:
            raise ValueError("Invalid Bluetooth packet size")
        data = bytearray()
        async with asyncio.timeout(90):
            while True:
                chunk = await lua(f"local s=frame.camera.read({length});if s and #s>0 then print((s:gsub('.',function(c)return string.format('%02x',c:byte())end))) else print('end') end")
                if chunk == "end":
                    break
                data.extend(bytes.fromhex(chunk))
                if len(data) > 2 * 1024 * 1024: raise ValueError("Photo exceeds 2 MB.")
        if not data.startswith(b"\xff\xd8") or not data.endswith(b"\xff\xd9"):
            raise ValueError("Incomplete camera image")
        return bytes(data)
    finally:
        if connected():
            await execute("frame.camera.power_save(true)")



def connected():
    return bool(client and client.is_connected)

async def hud(state):
    if connected():
        await execute(f'Hj.show("{state}")')

@asynccontextmanager
async def indicator(state):
    if not connected():
        yield
        return
    await hud(state)
    # Wait for the current BLE acknowledgement before issuing the next command.
    finished = asyncio.Event()
    async def ticking():
        while not finished.is_set():
            try: await asyncio.wait_for(finished.wait(), .55)
            except TimeoutError: await execute("Hj.tick()")
    timer = asyncio.create_task(ticking()) if state=="process" else None
    try:
        yield
    finally:
        finished.set()
        if timer: await timer
        if connected(): await hud("idle")

async def display(lines):
    if not isinstance(lines,list) or len(lines)>7 or any(not isinstance(x,str) or len(x)>8 or not x.isascii() or not x.isprintable() for x in lines):
        raise ValueError("Invalid display page.")
    await execute("frame.display.power_save(false)")
    await execute("frame.display.clear(0)")
    await execute("frame.display.set_font(0,8,1)")
    await hud("answer" if lines else "idle")
    for i, line in enumerate(lines):
        await execute(f"frame.display.text({json.dumps(line)},100,{68+i*8},0xFFFFFF)")
