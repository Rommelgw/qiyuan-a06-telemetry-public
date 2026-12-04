import argparse,base64,json,os,sqlite3,tempfile,hashlib
from pathlib import Path
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import ec
from .core import initialize,connect

def main():
    p=argparse.ArgumentParser();sub=p.add_subparsers(dest='cmd',required=True)
    s=sub.add_parser('init');s.add_argument('db')
    s=sub.add_parser('register');s.add_argument('registry');s.add_argument('export');s.add_argument('--fingerprint',required=True)
    s=sub.add_parser('revoke');s.add_argument('registry');s.add_argument('key_id')
    s=sub.add_parser('backup');s.add_argument('db');s.add_argument('destination')
    a=p.parse_args()
    if a.cmd=='init':initialize(a.db);return
    if a.cmd=='backup':
        target=Path(a.destination);target.parent.mkdir(parents=True,exist_ok=True)
        if target.exists():raise SystemExit('Destination already exists')
        fd,name=tempfile.mkstemp(prefix='.backup-',dir=target.parent);os.close(fd)
        try:
            src=connect(a.db,True);dst=sqlite3.connect(name)
            try:
                src.backup(dst,pages=256,sleep=0.1)
                if dst.execute('PRAGMA integrity_check').fetchone()[0]!='ok':raise RuntimeError('Integrity check failed')
            finally:src.close();dst.close()
            os.chmod(name,0o600);os.replace(name,target)
        finally:
            if os.path.exists(name):os.unlink(name)
        return
    registry=Path(a.registry);data=json.loads(registry.read_text()) if registry.exists() else {}
    if a.cmd=='register':
        item=json.loads(Path(a.export).read_text());der=base64.b64decode(item['public_key_der'],validate=True)
        fingerprint=hashlib.sha256(der).hexdigest()
        if fingerprint!=a.fingerprint.lower().replace(':',''):raise SystemExit('Fingerprint mismatch')
        key=serialization.load_der_public_key(der)
        if not isinstance(key,ec.EllipticCurvePublicKey) or not isinstance(key.curve,ec.SECP256R1):raise SystemExit('P-256 required')
        kid=fingerprint[:32]
        if item['key_id']!=kid or item['device_id']!='a06-'+kid[:16]:raise SystemExit('Identity mismatch')
        if kid in data:raise SystemExit('Key already registered; inspect registry before changing it')
        data[kid]={'device_id':item['device_id'],'public_key':key.public_bytes(serialization.Encoding.PEM,serialization.PublicFormat.SubjectPublicKeyInfo).decode(),'revoked':False}
    else:
        if a.key_id not in data:raise SystemExit('Unknown key')
        data[a.key_id]['revoked']=True
    registry.parent.mkdir(parents=True,exist_ok=True)
    fd,name=tempfile.mkstemp(prefix='.keys-',dir=registry.parent)
    try:
        with os.fdopen(fd,'w') as f:json.dump(data,f,indent=2);f.write('\n');f.flush();os.fsync(f.fileno())
        os.chmod(name,0o640)
        if registry.exists():os.chown(name,registry.stat().st_uid,registry.stat().st_gid)
        os.replace(name,registry)
    finally:
        if os.path.exists(name):os.unlink(name)
    print('Registry updated; restart ingest to load changes. No private keys were exported.')
if __name__=='__main__':main()
