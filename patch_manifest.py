#!/usr/bin/env python3
"""Turn the placeholder attribute android:autoRemoveFromRecents into
android:foregroundServiceType="mediaPlayback" in the compiled manifest of an apk.
Needed because only the API 23 android.jar is available to aapt here."""
import struct, sys, zipfile, shutil

OLD, NEW = "autoRemoveFromRecents", "foregroundServiceType"
NEW_ID, MEDIA = 0x01010599, 2

def patch(b):
    b = bytearray(b)
    assert struct.unpack_from('<H', b, 0)[0] == 0x0003
    off = struct.unpack_from('<H', b, 2)[0]
    idx = None; changed = 0
    while off < len(b):
        typ, hsz, size = struct.unpack_from('<HHI', b, off)
        if typ == 0x0001:  # string pool
            count, styles, flags, sstart, _ = struct.unpack_from('<IIIII', b, off + 8)
            utf8 = bool(flags & 0x100)
            for i in range(count):
                so = off + sstart + struct.unpack_from('<I', b, off + hsz + 4 * i)[0]
                if utf8:
                    p = so
                    p += 2 if b[p] & 0x80 else 1
                    n = b[p]; p += 1
                    if n & 0x80: n = ((n & 0x7f) << 8) | b[p]; p += 1
                    s = bytes(b[p:p + n]).decode('utf-8')
                    if s == OLD:
                        b[p:p + n] = NEW.encode(); idx = i
                else:
                    n = struct.unpack_from('<H', b, so)[0]; p = so + 2
                    if n & 0x8000: p += 2; n = ((n & 0x7fff) << 16) | struct.unpack_from('<H', b, so + 2)[0]
                    s = bytes(b[p:p + 2 * n]).decode('utf-16le')
                    if s == OLD:
                        b[p:p + 2 * n] = NEW.encode('utf-16le'); idx = i
            assert idx is not None, "placeholder string not found"
        elif typ == 0x0180:  # resource map
            assert idx is not None and idx < (size - hsz) // 4
            struct.pack_into('<I', b, off + hsz + 4 * idx, NEW_ID)
        elif typ == 0x0102:  # start element
            ext = off + hsz
            astart, asize, acount = struct.unpack_from('<HHH', b, ext + 8)
            ids = []
            for a in range(acount):
                ao = ext + astart + a * asize
                name = struct.unpack_from('<I', b, ao + 4)[0]
                ids.append(name)
                if name == idx:
                    assert a == acount - 1, "placeholder must be the last attribute"
                    struct.pack_into('<i', b, ao + 8, -1)            # raw value
                    struct.pack_into('<HBBI', b, ao + 12, 8, 0, 0x11, MEDIA)  # int hex
                    changed += 1
        off += size
    assert changed == 1, changed
    return bytes(b)

apk = sys.argv[1]
tmp = apk + '.tmp'
with zipfile.ZipFile(apk) as zi, zipfile.ZipFile(tmp, 'w') as zo:
    for it in zi.infolist():
        data = zi.read(it.filename)
        if it.filename == 'AndroidManifest.xml':
            data = patch(data)
        zo.writestr(it, data)
shutil.move(tmp, apk)
print("manifest patched: foregroundServiceType=mediaPlayback")
