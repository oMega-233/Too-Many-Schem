"""Build the offline player guide from both Markdown editions. Requires Python-Markdown 3.x."""
import base64
import html
import re
import struct
from pathlib import Path

import markdown

ROOT = Path(__file__).resolve().parents[1]
DOCS = ROOT / "docs"
OUT = ROOT / "build" / "too-many-schem-guide.html"


def screenshot(match):
    path = DOCS / match["path"]
    alt = html.escape(match["alt"], quote=True)
    png = path.read_bytes()
    width, height = struct.unpack(">II", png[16:24])
    data = base64.b64encode(png).decode("ascii")
    return (f'<figure><button aria-label="{alt}"><img alt="{alt}" width="{width}" height="{height}" '
            f'src="data:image/png;base64,{data}"></button></figure>')


def edition(lang, filename):
    source = (DOCS / filename).read_text(encoding="utf-8")
    intro, *chapters = source.split("\n## ")
    title, meta, start, toc = intro.strip().split("\n\n")
    version = meta.split(" · ", 2)[2]
    labels = re.findall(r"\[([^]]+)\]\(#([^)]+)\)", toc)
    nav, sections = [], []
    for i, ((label, anchor), chapter) in enumerate(zip(labels, chapters, strict=True), 1):
        heading, content = chapter.split("\n", 1)
        if heading.lower().replace(" ", "-") != anchor:
            raise ValueError(f"Broken section link in {filename}: {anchor}")
        target = f"{lang}-{i}"
        nav.append(f'<a href="#{target}"><span>{i:02}</span>{label}</a>')
        body = markdown.markdown(content)
        body = re.sub(r'<p><img alt="(?P<alt>[^"]*)" src="(?P<path>[^"]+)" /></p>', screenshot, body)
        if re.search(r'<img [^>]*src="(?!data:)', body):
            raise ValueError("Unembedded image")
        sections.append(f'<section id="{target}"><h2>{heading}</h2>{body}</section>')
    hidden = ' hidden' if lang == "en" else ''
    return (f'<article lang="{lang}"{hidden}><nav>{"".join(nav)}</nav>'
            f'<main><small>{version}</small><h1>{title[2:]}</h1>{markdown.markdown(start)}'
            f'{"".join(sections)}</main></article>')


PAGE = """<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>蓝图库增强操作速查 · Too Many Schem quick reference</title>
<style>
*{box-sizing:border-box}body{margin:0;background:#14161b;color:#e7e8eb;font:17px/1.75 system-ui,sans-serif}
header{position:sticky;top:0;background:#191c22;border-bottom:2px solid #ffd37f;z-index:1}
.bar,article{max-width:1240px;margin:auto;padding:0 4vw}
.bar{height:60px;display:flex;align-items:center;gap:14px}
b{margin-right:auto;font-size:15px}button{color:inherit;cursor:pointer;background:none;border:none;padding:0;font:inherit}
[aria-pressed=true],strong,small,span,a:hover{color:#ffd37f}
article:not([hidden]){display:grid;grid-template-columns:160px minmax(0,1fr);gap:48px;margin:36px auto 90px}
nav{position:sticky;top:92px;align-self:start;max-height:80vh;overflow:auto}
a{color:#bbc4d2;text-decoration:none;display:block;padding:6px 0}span{font:14px monospace;margin-right:12px}
h1,h2{line-height:1.3;margin:.3em 0 .65em;color:white}h1{font-size:clamp(28px,4vw,42px)}
section{scroll-margin-top:84px;border-top:1px solid #444956;padding-top:16px;margin-top:28px}
figure{margin:16px 0}figure button,img{display:block;width:100%;height:auto;cursor:zoom-in}
dialog{padding:0;max-width:98vw;max-height:97vh;border:0;background:#111}
dialog::backdrop{background:#000d}dialog img{width:clamp(980px,98vw,154vh);cursor:zoom-out}
@media(max-width:800px){body{font-size:16px}article:not([hidden]){display:block;margin-top:18px}
nav{position:static;display:flex;flex-wrap:wrap;gap:0 16px;font-size:14px;margin-bottom:20px}
nav span{display:none}.bar{gap:10px}b{font-size:13px}}
</style></head><body>
<header><div class="bar"><b>Too Many Schem · 蓝图库增强</b>
<button lang="zh-CN" aria-pressed="true">简体中文</button>
<button lang="en" aria-pressed="false">English</button></div></header>
GUIDES
<dialog><img alt=""></dialog>
<script>
const pages=[...document.querySelectorAll('article')], buttons=document.querySelectorAll('header button');
function show(lang,index){
  document.documentElement.lang=lang;
  for(const page of pages)page.hidden=page.lang!==lang;
  for(const button of buttons)button.setAttribute('aria-pressed',String(button.lang===lang));
  if(index)document.getElementById(lang+'-'+index).scrollIntoView();
  else window.scrollTo(0,0);
}
for(const button of buttons)button.onclick=()=>{
  const sections=[...document.querySelectorAll('article:not([hidden]) section')];
  const atEnd=window.scrollY+window.innerHeight>=document.documentElement.scrollHeight-1;
  const current=atEnd ? sections.at(-1) : sections.findLast(s=>s.getBoundingClientRect().top<140);
  const index=current?.id.split('-').pop();
  history.replaceState(null,'',index?'#'+button.lang+'-'+index:('#'+button.lang));
  show(button.lang,index);
};
function navigate(){
  const match=location.hash.match(/^#(zh-CN|en)(?:-(\\d+))?$/);
  if(match && (!match[2] || document.getElementById(match[0].slice(1))))show(match[1],match[2]);
}
window.onhashchange=navigate;
navigate();
const dialog=document.querySelector('dialog');
for(const btn of document.querySelectorAll('figure button'))btn.onclick=()=>{
  dialog.replaceChildren(btn.firstElementChild.cloneNode());dialog.showModal();
};
dialog.onclick=()=>dialog.close();
</script></body></html>
"""
if __name__ == "__main__":
    OUT.parent.mkdir(exist_ok=True)
    guides = edition("zh-CN", "guide.zh-CN.md") + edition("en", "guide.md")
    OUT.write_text(PAGE.replace("GUIDES", guides), encoding="utf-8")
    print(OUT)
