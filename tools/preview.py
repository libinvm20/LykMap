"""Build the optional, self-contained UI preview. No server or external requests."""
from pathlib import Path
from base64 import b64encode
import sys

project = Path(__file__).resolve().parent.parent
web = project / 'src/main/resources/web'
def read(name):
    return (web / name).read_text(encoding='utf-8')

img = 'data:image/svg+xml;base64,' + b64encode((web / 'logo.svg').read_bytes()).decode()
page = read('index.html').replace('"/logo"', '"'+img+'"').replace('"/favicon"', '"'+img+'"')
page = page.replace('<link rel="stylesheet" href="/style.css">', '<style>' + read('style.css') + '</style>')
page = page.replace('<script src="/pack.js"></script>', '<script>\n' + read('pack.js') + '\n</script>')
page = page.replace('<script src="/detail.js"></script>', '<script>\n' + read('detail.js') + '\n</script>')
preview = (project / 'tools/preview.js').read_text(encoding='utf-8')
page = page.replace('<script src="/app.js"></script>', '<script>\n' + preview + '\n' + read('app.js') + '\n</script>')
Path(sys.argv[1] if len(sys.argv)>1 else 'LykMap-preview.html').write_text(page,encoding='utf-8')
