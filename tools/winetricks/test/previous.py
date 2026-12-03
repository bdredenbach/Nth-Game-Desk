"""Prepare Microsoft's original 14.36 x86 MSI fixtures for an in-place repair test."""
import hashlib
from pathlib import Path
import subprocess
import urllib.request
from xml.etree import ElementTree

folder = Path('previous')
folder.mkdir(exist_ok=True)
digest = '5365a927487945ecb040e143ea770adbb296074ece4021b1d14213bde538c490'
url = 'https://download.visualstudio.microsoft.com/download/pr/eaab1f82-787d-4fd7-8c73-f782341a0c63/' + digest.upper() + '/VC_redist.x86.exe'
with urllib.request.urlopen(url, timeout=60) as response:
    installer = response.read()
assert hashlib.sha256(installer).hexdigest() == digest
exe = folder/'old.exe'
exe.write_bytes(installer)
def extract(name, target):
    subprocess.run(['cabextract', '-q', '-F', name, '-d', str(folder), str(exe)], check=True)
    (folder/name).replace(folder/target)
extract('0', 'manifest.xml')
manifest = ElementTree.parse(folder/'manifest.xml')
for label in ['Minimum', 'Additional']:
    prefix = 'packages\\vcRuntime'+label+'_x86\\'
    sub = folder/label
    sub.mkdir(exist_ok=True)
    for node in manifest.iter():
        original = node.get('FilePath', '')
        if original.startswith(prefix):
            name = original[len(prefix):]
            extract(node.attrib['SourcePath'], label+'/'+('package.msi' if name.endswith('.msi') else name))
    assert (sub/'package.msi').is_file() and (sub/'cab1.cab').is_file()
