import numpy as np
im=Image.open(f'{d}/chelsea.png').convert('RGB'); im=im.resize((im.width*4,im.height*4)); im.point(lambda v:min(255,int(v*1.05+4))).filter(ImageFilter.GaussianBlur(3)).save('pics/cat2.jpg')
big=Image.open(f'{d}/coffee.png').convert('RGB').resize((4000,3000)); a=np.asarray(big).astype(int)+np.random.default_rng(1).integers(-14,15,(3000,4000,3)); big=Image.fromarray(a.clip(0,255).astype('uint8'))
e=Image.Exif(); e[0x0112]=6; e[0x010F]='TestCam'; e.get_ifd(0x8769)[0x9003]='2026:05:04 03:02:01'; big.save('pics/big.jpg',quality=97,exif=e)
