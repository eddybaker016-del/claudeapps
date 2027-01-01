from PIL import Image
for f in ('pics/big.jpg','small.jpg'):
    i=Image.open(f); x=i.getexif(); print('EXIF',f,i.size,x.get(0x112),x.get(0x10f),x.get_ifd(0x8769).get(0x9003))
