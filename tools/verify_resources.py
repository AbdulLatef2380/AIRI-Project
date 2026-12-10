from pathlib import Path
import re
import json
import xml.etree.ElementTree as ET
root=Path(__file__).resolve().parents[1]
keys=set()
for p in (root/'app/src/main/res').glob('values*/strings.xml'):
    tree=ET.parse(p)
    keys |= {e.attrib['name'] for e in tree.getroot() if e.tag=='string'}
# The Google Services Gradle plugin generates default_web_client_id from the
# checked-in google-services.json; it is intentionally absent from source
# res/values. Validate the generator input instead of treating the generated
# resource as a missing source string.
google_services = root/'app/google-services.json'
if google_services.exists():
    config = json.loads(google_services.read_text(encoding='utf-8'))
    has_web_client = any(
        oauth.get('client_type') == 3 and bool(oauth.get('client_id'))
        for client in config.get('client', [])
        for oauth in client.get('oauth_client', [])
    )
    if has_web_client:
        keys.add('default_web_client_id')
missing=[]
for p in (root/'app/src/main/java').rglob('*.kt'):
    for k in re.findall(r'R\.string\.([A-Za-z0-9_]+)', p.read_text()):
        if k not in keys: missing.append((str(p),k))
if missing:
    raise SystemExit('\n'.join(f'{p}: {k}' for p,k in sorted(set(missing))))
print(f'resource references ok: {len(keys)} keys')
