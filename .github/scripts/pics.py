import skimage, os
from PIL import Image, ImageFilter
d=os.path.join(os.path.dirname(skimage.__file__),'data'); os.makedirs('pics',exist_ok=True)
for n in ('chelsea','coffee'):
    im=Image.open(f'{d}/{n}.png').convert('RGB'); im=im.resize((im.width*4,im.height*4)); im.save(f'pics/{n}.jpg')
im.filter(ImageFilter.GaussianBlur(22)).save('pics/blurred.jpg')
Image.new('RGB',(1080,2000),(60,110,210)).save('pics/Screenshot_1.png')
import numpy as np
im=Image.open(f'{d}/chelsea.png').convert('RGB'); im=im.resize((im.width*4,im.height*4)); im.point(lambda v:min(255,int(v*1.05+4))).filter(ImageFilter.GaussianBlur(3)).save('pics/cat2.jpg')
big=Image.open(f'{d}/coffee.png').convert('RGB').resize((4000,3000)); a=np.asarray(big).astype(int)+np.random.default_rng(1).integers(-14,15,(3000,4000,3)); big=Image.fromarray(a.clip(0,255).astype('uint8'))
e=Image.Exif(); e[0x0112]=6; e[0x010F]='TestCam'; e.get_ifd(0x8769)[0x9003]='2026:05:04 03:02:01'; big.save('pics/big.jpg',quality=97,exif=e)
