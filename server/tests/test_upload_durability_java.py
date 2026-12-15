import os,shutil,subprocess
from pathlib import Path

import pytest


def jdk_commands():
    suffix='.exe' if os.name=='nt' else ''
    candidates=[]
    if home:=os.environ.get('JAVA_HOME'):
        candidates.append(Path(home)/'bin'/('javac'+suffix))
    if javac:=shutil.which('javac'):
        candidates.append(Path(javac))
    for javac in candidates:
        java=javac.with_name('java'+suffix)
        if javac.is_file() and java.is_file():
            return str(javac),str(java)
    return None,None


def test_upload_durability_contract_java(tmp_path):
    javac,java=jdk_commands()
    if not javac or not java:
        pytest.skip('JDK required for uploader durability contract check')
    root=Path(__file__).resolve().parents[2]
    subprocess.run([
        javac,'-d',str(tmp_path),
        str(root/'src/org/qiyuan/community/telemetry/IngestResponse.java'),
        str(root/'src/org/qiyuan/community/telemetry/RouteBatch.java'),
        str(root/'checks/UploadDurabilityCheck.java'),
    ],check=True)
    subprocess.run([
        java,'-cp',str(tmp_path),
        'org.qiyuan.community.telemetry.UploadDurabilityCheck',
    ],check=True)
