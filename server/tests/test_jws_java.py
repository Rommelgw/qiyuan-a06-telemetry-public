import base64,json,os,subprocess
from pathlib import Path
import jwt
from cryptography.hazmat.primitives import serialization

def test_java_signatures_match_python(tmp_path):
    root=Path(__file__).resolve().parents[2]
    java=Path(os.environ.get('JAVA_HOME','/usr'))/'bin'
    if not (java/'javac').exists():
        import pytest;pytest.skip('JDK required for Android/server ES256 interoperability check')
    payload=tmp_path/'payload.json';payload.write_text(json.dumps({'test':'проверка Unicode','value':51}))
    subprocess.run([str(java/'javac'),'-d',str(tmp_path),str(root/'src/org/qiyuan/community/telemetry/JwsCodec.java'),str(root/'checks/JwsInteropCheck.java')],check=True)
    subprocess.run([str(java/'java'),'-cp',str(tmp_path),'org.qiyuan.community.telemetry.JwsInteropCheck',str(payload),str(tmp_path)],check=True)
    key=serialization.load_der_public_key(base64.b64decode((tmp_path/'public.der.b64').read_text()))
    for token in (tmp_path/'tokens.txt').read_text().splitlines():assert jwt.decode(token,key,algorithms=['ES256'])==json.loads(payload.read_text())
