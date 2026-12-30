"""Optional browser regression test. Uses synthetic pixels, a minimal palette and no game files."""
import io
import json
import os
from pathlib import Path
import struct
import subprocess
import sys
import tempfile
import zipfile
import zlib

from playwright.sync_api import sync_playwright


def chunk(name, payload):
    return struct.pack('>I', len(payload)) + name + payload + struct.pack('>I', zlib.crc32(name + payload))


def png(size, pixel):
    header = struct.pack('>IIBBBBB', size, size, 8, 6, 0, 0, 0)
    scan = b''.join(b'\0' + b''.join(bytes(pixel(x, y)) for x in range(size)) for y in range(size))
    return b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', header) + chunk(b'IDAT', zlib.compress(scan)) + chunk(b'IEND', b'')


def pack():
    data = io.BytesIO()
    with zipfile.ZipFile(data, 'w', zipfile.ZIP_DEFLATED) as f:
        root = 'wrapped/assets/test/'
        f.writestr(root + 'blockstates/log.json', json.dumps({'variants': {
            'axis=y': {'model': 'test:block/log'},
            'axis=x': {'model': 'test:block/log', 'x': 90, 'y': 90}
        }}))
        f.writestr(root + 'models/block/log.json', json.dumps({
            'parent': 'test:block/base', 'textures': {'top': 'test:block/end', 'side': 'test:block/bark'}}))
        f.writestr(root + 'models/block/base.json', json.dumps({'elements': [{
            'from': [0, 0, 0], 'to': [16, 16, 16],
            'faces': {'up': {'texture': '#top'}, 'north': {'texture': '#side'}}
        }]}))
        f.writestr(root + 'textures/block/end.png', png(16, lambda x, y: (99, 33, 7, 255)), zipfile.ZIP_STORED)
        f.writestr(root + 'textures/block/bark.png', png(32, lambda x, y: (x, y, 77, 255)))
        f.writestr('assets/minecraft/textures/block/grass_block_top.png', png(16, lambda x, y: (87, 87, 87, 255)))
    return {'name': 'test.zip', 'mimeType': 'application/zip', 'buffer': data.getvalue()}


def test(page):
    page.set_default_timeout(10000)
    page.click('#layerButton')
    page.click('#packOpen')
    page.uncheck('#packRemember')
    page.set_input_files('#packInput', pack())
    page.wait_for_function("document.querySelector('#packStatus').textContent.startsWith('3 block textures')")
    # Include an unknown column, a missing texture, and a high-byte palette index.
    ids = bytearray(2 * 65536)
    ids[:4] = b'\1\2\0\1'
    ids[65536 + 3] = 1
    names = ['test:log,axis=y', 'test:unknown'] + ['test:missing'] * 254 + ['test:log,axis=x']
    raw = bytes(ids) + '\n'.join(names).encode()
    payload = chunk(b'lyBS', b'\1' + zlib.compress(raw))
    result = page.evaluate("""async bytes=>{
      const img={},s={};
      await LykPack.attach(img,new Blob([new Uint8Array(bytes)]),0);
      await LykPack.prepare(img,s,()=>{});
      const rgb=(i,q)=>LykPack.face(s,i,10,0,q)?.pixels.slice(0,3);
      return [Array.from(rgb(0,16)),!rgb(1,16),!rgb(2,16),Array.from(rgb(3,32)),LykPack.resolution];
    }""", list(payload))
    assert result == [[99, 33, 7], True, True, [31, 0, 77], 32], result
    # Both pre-palette tiles and unclassified columns of mixed tiles should use real pack pixels.
    fallback = page.evaluate("""()=>{
      const mixed = {faces: [null], ids: new Uint8Array(2 * 65536)};
      return [{}, mixed].map(s => LykPack.face(s,0,1,0,16)?.pixels[0]);
    }""")
    assert fallback == [87, 87], fallback
    page.set_input_files('#packInput', dict(pack(), buffer=b'invalid'))
    page.wait_for_function("document.querySelector('#packStatus').textContent.startsWith('Could not')")
    assert page.text_content('#packBadge') == 'On'
    page.click('#packRemove')
    assert page.text_content('#packBadge') == 'Off'


if __name__ == '__main__':
    with tempfile.TemporaryDirectory() as folder, sync_playwright() as pw:
        preview = Path(folder) / 'preview.html'
        subprocess.run([sys.executable, str(Path(__file__).with_name('preview.py')), str(preview)], check=True)
        browser = pw.chromium.launch(executable_path=os.environ.get('CHROMIUM'))
        tab = browser.new_page()
        errors = []
        tab.on('pageerror', lambda err: errors.append(str(err)))
        tab.goto(preview.as_uri())
        test(tab)
        browser.close()
        assert not errors, errors
        print('Pack decoding, block states, rotated pixels, fallback and reset passed.')
