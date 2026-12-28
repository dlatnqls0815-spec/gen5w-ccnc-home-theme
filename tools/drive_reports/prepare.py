"""Prepare private receiver and build inputs under ignored private/, never in source."""
import hashlib, json, re, secrets, sys
from pathlib import Path
here = Path(__file__).resolve().parent
p = here.parents[1] / "private" / "drive-reports"
p.mkdir(exist_ok=True, parents=True)
code = (here/"Code.gs").read_text(encoding="utf8")
for role in ("owner", "guest"):
    k = p/(role+".key")
    if not k.exists():
        k.write_text(secrets.token_hex(32),encoding="ascii")
    token = k.read_text(encoding="ascii").strip()
    assert re.fullmatch("[0-9a-f]{64}", token)
    code = code.replace(role.upper()+"_DIGEST",hashlib.sha256(token.encode()).hexdigest())
    if len(sys.argv)>1:
        url = sys.argv[1].strip()
        if not re.fullmatch(r"https://script\.google\.com/macros/s/[A-Za-z0-9_-]{20,200}/exec",url):
            raise ValueError("Expected Google web app execution URL")
        (p/(role+".json")).write_text(json.dumps(dict(url=url,key=token,role=role)),encoding="ascii")
(p/"Code.gs").write_text(code,encoding="utf8")
