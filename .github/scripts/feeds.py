import re,html,urllib.request
UA='Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36'
def get(u): return urllib.request.urlopen(urllib.request.Request(u,headers={'User-Agent':UA}),timeout=25).read()
def size(u):
    try:
        b=get(u); open('/tmp/i','wb').write(b)
        import subprocess; return f"{len(b)//1024}KB {subprocess.run(['identify','-format','%wx%h %m','/tmp/i[0]'],capture_output=True,text=True).stdout or b[:8]}"
    except Exception as e: return f'FAIL {e}'
def sub(a,b): return lambda u: re.sub(a,b,u,count=1)
T={'https://feeds.bbci.co.uk/news/world/rss.xml':(r'<media:thumbnail[^>]*url="([^"]+)',[sub('/standard/240/','/standard/640/'),sub('/standard/240/','/standard/800/'),sub('/standard/240/','/standard/976/')]),
'https://www.cbsnews.com/feeds/rss/main.rss':(r'<image>([^<]+)',[sub('/thumbnail/50x40/','/thumbnail/1200x630/'),sub('/thumbnail/50x40/','/thumbnail/640x360/'),sub('/thumbnail/50x40/[^/]+/','/')]),
'https://feeds.npr.org/1001/rss.xml':(r"<img src='([^']+)",[sub(r'/resize/[^/]+/','/resize/800/'),sub(r'/resize/[^/]+/','/resize/800x/')]),
'https://www.cbc.ca/webfeed/rss/rss-canada':(r"<img src='([^']+)",[sub('/full/max/','/full/780,/'),lambda u:u+'%2CResize%3D780',lambda u:u.split('?')[0]+'?im=Resize%3D780']),
'https://feeds.content.dowjones.io/public/rss/RSSMarketsMain':(r'<media:content[^>]*url="([^"]+)',[lambda u:u+'?width=700']),
'https://feeds.content.dowjones.io/public/rss/mw_topstories':(r'<media:content[^>]*url="([^"]+)',[lambda u:u+'?width=700']),
'https://financialpost.com/feed':(r'<media:thumbnail[^>]*url="([^"]+)',[lambda u:u+'?w=800&quality=75']),
'https://globalnews.ca/feed/':(r'<media:content[^>]*url="([^"]+)',[lambda u:u.split('?')[0]+'?w=800']),
'https://www.tvanouvelles.ca/rss.xml':(r'<media:content[^>]*url="([^"]+)',[sub(r'([?&])width=\d+',r'\1width=800')]),
'https://feeds.nbcnews.com/nbcnews/public/news':(r'<media:content[^>]*url="([^"]+)',[sub('t_fit_1500w','t_fit_760w')]),
'https://feeds.skynews.com/feeds/rss/world.xml':(r'<media:thumbnail[^>]*url="([^"]+)',[sub('1920x1080','768x432')]),
'https://moxie.foxnews.com/google-publisher/latest.xml':(r'<media:content[^>]*url="([^"]+)',[]),
'https://www.pbs.org/newshour/feeds/rss/headlines':(r'<media:content[^>]*url="([^"]+)',[]),
'https://rss.nytimes.com/services/xml/rss/nyt/World.xml':(r'<media:content[^>]*url="([^"]+)',[]),
'https://www.theguardian.com/world/rss':(r'<media:content[^>]*url="([^"]+)',[]),
'https://feeds.businessinsider.com/custom/all':(r'<media:thumbnail[^>]*url="([^"]+)',[lambda u:u.split('?')[0]+'?width=800&format=jpeg']),
'https://www.ctvnews.ca/arc/outboundfeeds/rss/category/canada/?outputType=xml':(r'<media:content[^>]*url="([^"]+)',[]),
}
for f,(p,v) in T.items():
    print('##',f)
    try: L=re.findall(p,get(f).decode('utf-8','replace'))
    except Exception as e: print('  FAIL',e); continue
    for u in L[:2]:
        u=html.unescape(u); print('  orig',size(u),u[:200])
        for g in v: n=g(u); print('   var',size(n),n[:200])
