import subprocess, sys, io, os, time
from PIL import Image
ADB=[os.path.expanduser("~/Library/Android/sdk/platform-tools/adb"),"-s","<your-device-serial>"]
OUT=sys.argv[1]
def sh(*a): subprocess.run(ADB+["shell"]+list(a),check=True)
def shot():
    b=subprocess.run(ADB+["exec-out","screencap","-p"],capture_output=True,check=True).stdout
    return Image.open(io.BytesIO(b)).convert("RGB")
def star_on(im): return sum(im.getpixel((200,2905)))>100
sh("input","tap","238","2905"); time.sleep(1.5)
n=0; misses=0
while n<300:
    im=shot(); im.save(f"{OUT}/f{n:03d}.png"); n+=1
    if not star_on(im):
        misses+=1
        if misses>=2: break
    sh("input","swipe","720","2450","720","1750","900"); time.sleep(1.0)
print("frames",n)
