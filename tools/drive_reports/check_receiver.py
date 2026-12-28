"""Send only synthetic data to the configured Google deployment. Do not upload customer logs."""
from pathlib import Path
import json, time, urllib.request, urllib.parse, uuid
base = Path(__file__).resolve().parents[2]/"private"/"drive-reports"

class Receipt(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        u = urllib.parse.urlsplit(newurl)
        if code not in (302,303) or u.scheme!='https' or u.netloc!='script.googleusercontent.com':
            raise ValueError("Unexpected redirect - check deployment and permissions")
        return urllib.request.Request(newurl,method="GET")

opener=urllib.request.build_opener(Receipt)
for role in ('owner','guest'):
    cfg=json.loads((base/(role+'.json')).read_text(encoding='utf8'))
    url=cfg['url']
    if not url.startswith('https://script.google.com/macros/s/') or 'LOCALTEST' in url:
        raise ValueError("Need live deployment URL")
    event={'id':uuid.uuid4().hex,'time':int(time.time()*1000),'key':cfg['key'],'version':'1.0.193',
           'actions':[],'frames':[],'event':'test','error':'none','heap':0,'uptime':0,'count':1,'clock':'ok'}
    for _ in range(2):
        req=urllib.request.Request(url,data=json.dumps(event).encode(),headers={'Content-Type':'application/json'})
        with opener.open(req,timeout=30) as r:
            if r.read(128).decode().strip()!='saved:'+event['id']:
                raise RuntimeError(role+" receipt failed")
    print(role,'saved',event['id'])
