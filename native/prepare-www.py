# Copia la app compilada (../docs) a www/ para la versión nativa.
# En la app nativa no hace falta el service worker (los archivos ya están dentro del APK).
import shutil, pathlib, re
src, dst = pathlib.Path('../docs'), pathlib.Path('www')
if dst.exists(): shutil.rmtree(dst)
shutil.copytree(src, dst)
(dst/'sw.js').unlink(missing_ok=True)
(dst/'.nojekyll').unlink(missing_ok=True)
html = (dst/'index.html').read_text()
html, n = re.subn(r"if\('serviceWorker' in navigator\).*?\n", "", html)
assert n == 1, 'no encontré el registro del service worker'
html = html.replace('<link rel="manifest" href="manifest.webmanifest">', '')
(dst/'index.html').write_text(html)
print('www listo')
