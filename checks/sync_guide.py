"""Sync the shared guide into offline WebView HTML and private server static assets."""
from pathlib import Path
import re
root=Path(__file__).resolve().parents[1]
code=(root/'assets/signal-guide.js').read_text()
assert '</script' not in code.lower()
page=root/'assets/dashboard.html'
replacement='<!-- SIGNAL_GUIDE_START -->\n<script>\n'+code+'\n</script>\n<!-- SIGNAL_GUIDE_END -->'
text,count=re.subn(r'<!-- SIGNAL_GUIDE_START -->[\s\S]*?<!-- SIGNAL_GUIDE_END -->',lambda _:replacement,page.read_text())
assert count==1
import xml.etree.ElementTree as ET
version=ET.parse(root/'AndroidManifest.xml').getroot().get('{http://schemas.android.com/apk/res/android}versionName')
text,count=re.subn(r'v\d+\.\d+\.\d+</div></aside>',lambda _: 'v'+version+'</div></aside>',text)
assert count==1
page.write_text(text)
(root/'server/qiyuan/static/signal-guide.js').write_text(code)

# Startup diagnostics use the same presentation in the offline WebView and private site.
startup=(root/'assets/startup-guide.js').read_text()
assert '</script' not in startup.lower()
(root/'server/qiyuan/static/startup-guide.js').write_text(startup)
page=root/'assets/dashboard.html'
html=page.read_text()
start='<!-- STARTUP_GUIDE_START -->'
end='<!-- STARTUP_GUIDE_END -->'
a=html.index(start);b=html.index(end,a)+len(end)
page.write_text(html[:a]+start+'\n<script>\n'+startup+'\n</script>\n'+end+html[b:])

# Embed the private panel's renderer without its networking or history code.
static=root/'server/qiyuan/static'
app=(static/'app.js').read_text()
helpers='\n'.join(line for line in app.splitlines() if line.startswith(('const $=','function text(')))
renderer=app.split('// OVERVIEW_START\n')[1].split('// OVERVIEW_END')[0]
styles=re.findall(r'/\* OVERVIEW_START \*/(.*?)/\* OVERVIEW_END \*/',(static/'style.css').read_text(),re.S)
assert len(styles)==2 and '</script' not in renderer and all('</style' not in s for s in styles)
# Scope shared selectors to avoid affecting Android settings and diagnostics.
def scope(match):
    selector=match[1].strip()
    if selector.startswith('@'):return match[0]
    return '\n'+','.join('.overview '+part for part in selector.split(','))+'{'
css=re.sub(r'([^{}]+)\{',scope,'\n'.join(styles))
block='<style>'+css+'</style>\n<script>\n'+helpers+'\n'+renderer+'</script>'
html,count=re.subn(r'<!-- OVERVIEW_START -->.*?<!-- OVERVIEW_END -->',lambda _: '<!-- OVERVIEW_START -->\n'+block+'\n<!-- OVERVIEW_END -->',page.read_text(),flags=re.S)
assert count==1
page.write_text(html)
