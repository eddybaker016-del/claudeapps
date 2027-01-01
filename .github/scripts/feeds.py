import re,urllib.request,concurrent.futures as c
L='''feeds.content.dowjones.io/public/rss/RSSMarketsMain
feeds.feedburner.com/FP_TopStories
financialpost.com/feed
www.cnbc.com/id/100003114/device/rss/rss.html
www.cnbc.com/id/20910258/device/rss/rss.html
feeds.marketwatch.com/marketwatch/topstories
feeds.content.dowjones.io/public/rss/mw_topstories
feeds.businessinsider.com/custom/all
www.businessinsider.com/rss
feeds.bbci.co.uk/news/business/rss.xml
www.lapresse.ca/affaires/economie/rss
www.lapresse.ca/affaires/rss
finance.yahoo.com/news/rssindex
www.cbc.ca/webfeed/rss/rss-business
www.lapresse.ca/actualites/rss
globalnews.ca/montreal/feed/
globalnews.ca/feed/
globalnews.ca/canada/feed/
www.cbc.ca/webfeed/rss/rss-topstories
www.cbc.ca/webfeed/rss/rss-canada
ici.radio-canada.ca/info/rss/info
ici.radio-canada.ca/info/rss/info/en-continu
ici.radio-canada.ca/info/rss/regions/montreal-environs/en-continu
www.journaldemontreal.com/actualite/rss.xml
www.journaldemontreal.com/rss.xml
www.tvanouvelles.ca/rss.xml
www.ledevoir.com/rss/manchettes.xml
www.ctvnews.ca/arc/outboundfeeds/rss/category/canada/?outputType=xml
feeds.nbcnews.com/nbcnews/public/news
www.cbsnews.com/feeds/rss/main.rss
feeds.npr.org/1001/rss.xml
www.pbs.org/newshour/feeds/rss/headlines
feeds.feedburner.com/foxnews/latest
moxie.foxnews.com/google-publisher/latest.xml
abcnews.go.com/abcnews/topstories
abcnews.com/abcnews/topstories
rss.nytimes.com/services/xml/rss/nyt/HomePage.xml
rss.nytimes.com/services/xml/rss/nyt/US.xml
www.aljazeera.com/xml/rss/all.xml
feeds.skynews.com/feeds/rss/world.xml
feeds.bbci.co.uk/news/world/rss.xml
www.theguardian.com/world/rss
rss.dw.com/rdf/rss-en-top
rss.dw.com/rdf/rss-en-all
www.france24.com/en/rss
rss.nytimes.com/services/xml/rss/nyt/World.xml'''.split()
UA='Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36 NewsReader/1.0'
def go(u):
    try:
        with urllib.request.urlopen(urllib.request.Request('https://'+u,headers={'User-Agent':UA,'Accept':'application/rss+xml, application/xml, text/xml, */*'}),timeout=25) as r: raw=r.read();fin=r.url;ct=r.headers.get('content-type')
    except Exception as e: return f'## {u}\n  FAIL {e}'
    t=raw.decode('utf-8','replace'); it=re.findall(r'<(?:item|entry)[\s>].*?</(?:item|entry)>',t,re.S)
    tags={k:sum(bool(re.search(p,i)) for i in it) for k,p in dict(mcontent=r'<media:content',mthumb=r'<media:thumbnail',encl=r'<enclosure',img=r'(?:<|&lt;)img',img169=r'<image').items()}
    d=[re.search(r'<(?:pubDate|dc:date|published|updated)[^>]*>([^<]*)',i) for i in it[:1]]
    first=re.sub(r'\s+',' ',it[0])[:1100] if it else t[:200]
    return f'## {u}\n  n={len(it)} bytes={len(raw)} ct={ct} final={fin} date={d[0].group(1) if d and d[0] else None} {tags}\n  {first}'
with c.ThreadPoolExecutor(12) as x:
    for r in x.map(go,L): print(r,flush=True)
