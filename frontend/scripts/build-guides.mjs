import fs from 'node:fs/promises';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {buildGuideCatalog} from './build-guide-catalog.mjs';
const root=path.dirname(path.dirname(fileURLToPath(import.meta.url)));
const dist=process.env.SHTURMAN_GUIDE_OUTPUT?path.resolve(process.env.SHTURMAN_GUIDE_OUTPUT):path.join(root,'dist');
const articles=JSON.parse(await fs.readFile(path.join(root,'content/guides.json'),'utf8'));
const catalog=JSON.parse(await fs.readFile(path.join(root,'content/guide-catalog.json'),'utf8'));
const art=JSON.parse(await fs.readFile(path.join(root,'src/city-art.json'),'utf8'));
const env=process.env.SHTURMAN_PUBLIC_ORIGIN;
const origin=env?new URL(env):null;
if(origin&&(origin.protocol!=='https:'||origin.pathname!=='/'||origin.search||origin.hash||origin.username||origin.password))throw new Error('Use HTTPS origin without path');
const publicUrl=route=>origin?new URL(route,origin).href:'';
const e=v=>String(v).replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;').replaceAll('"','&quot;').replaceAll("'",'&#39;');
const href=v=>e(v);
const brand='<a class="catalog-brand" href="/" aria-label="Штурман AI, главная"><img src="/brand.svg" alt="" width="38" height="38"><span>Штурман <b>AI</b><small>ПУТЕШЕСТВУЙ С УМОМ</small></span></a>';
const header='<header class="catalog-header">'+brand+'<nav id="catalog-navigation" aria-label="Навигация"><a href="/#cities">Вдохновение</a><a href="/#/routes">Маршруты</a><a href="/guides/" aria-current="page">Путеводители</a></nav><button type="button" class="catalog-menu" aria-label="Открыть меню" aria-expanded="false" aria-controls="catalog-navigation" hidden>☰</button><button type="button" class="theme-button" aria-label="Сменить тему" hidden>☾</button><a class="login-button" href="/#/login">Войти</a></header>';
const footer='<footer class="catalog-footer">'+brand+'<a href="/guides/">Все путеводители</a><a href="/">На главную</a><span>Путеводители по России</span></footer>';
const heading=a=>'Куда сходить и что посмотреть '+a.where;
const write=async(route,content)=>{const file=path.join(dist,route.endsWith('/')?route.slice(1)+'index.html':route.slice(1));await fs.mkdir(path.dirname(file),{recursive:true});await fs.writeFile(file,content,'utf8')};
const articleIds=new Set(articles.map(a=>a.id));
if(articles.length!==catalog.length||articleIds.size!==catalog.length||catalog.some(c=>!articleIds.has(c.id)))throw new Error('Article catalog mismatch');
function gallery(city){
 const frames=(city?art.filter(p=>p.city===city):art).map(p=>({...p,name:catalog.find(c=>c.id===p.city)?.city||''}));
 if(!frames.length)throw new Error('Missing artwork: '+city);
 const first=frames[0];
 return {frames,backdrop:'<div class="catalog-backdrop guide-art-backdrop" aria-hidden="true" data-gallery="'+e(JSON.stringify(frames))+'"><picture class="catalog-frame"><source media="(max-width:700px)" srcset="'+href(first.small)+'"><img src="'+href(first.src)+'" alt="" fetchpriority="high"></picture><div class="catalog-shade"></div></div>',toolbar:'<div class="catalog-toolbar"><span data-art-label>'+e(first.name)+' · '+e(first.description)+'</span><span data-art-count>1/'+frames.length+'</span><div class="art-buttons" hidden><button type="button" data-step="-1" aria-label="Предыдущая картина">‹</button><button type="button" data-pause aria-label="Остановить смену картин">Ⅱ</button><button type="button" data-step="1" aria-label="Следующая картина">›</button></div></div>'};
}
function page({title,description,route,body,image,structured,backdrop,extraTitle=''}){
 const canonical=origin?'<link rel="canonical" href="'+href(publicUrl(route))+'">':'<meta name="robots" content="noindex,nofollow">';
 return '<!doctype html><html lang="ru"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>'+e(title)+' | Штурман ИИ</title><meta name="description" content="'+e(description)+'">'+canonical+'<meta property="og:title" content="'+e(title)+'"><meta property="og:description" content="'+e(description)+'">'+(image&&origin?'<meta property="og:image" content="'+href(publicUrl(image))+'">':'')+'<link rel="icon" href="/brand.svg" type="image/svg+xml"><link rel="stylesheet" href="/catalog-fonts.css"><link rel="stylesheet" href="/guide-catalog.css"><link rel="stylesheet" href="/guide-article.css"><script defer src="/guide-catalog.js"></script>'+(structured&&origin?'<script type="application/ld+json">'+JSON.stringify({...structured,url:publicUrl(route)}).replaceAll('<','\\u003c')+'</script>':'')+'</head><body>'+backdrop+header+body+footer+'</body></html>';
}
for(const a of articles){
 const c=catalog.find(c=>c.id===a.id);
 const g=gallery(a.id);
 if(!c||g.frames.length!==2||a.sections.length<4||a.sources.length<1)throw new Error('Incomplete article: '+a.id);
 const first=g.frames[0],second=g.frames[1],demo=['spb','kazan','sochi','samara','moscow'].includes(a.id);
 const description=heading(a)+' самостоятельно: главные места, идеи маршрута, советы по бюджету и поездкам с детьми.';
 const sections=a.sections.map(([h,b],i)=>'<section id="section-'+(i+1)+'" class="article-section"><h2><span aria-hidden="true" class="section-number">'+String(i+1).padStart(2,'0')+'</span>'+e(h)+'</h2><p>'+e(b)+'</p></section>').join('');
 const toc=a.sections.map(([h],i)=>'<li><a href="#section-'+(i+1)+'">'+e(h)+'</a></li>').join('');
 const sources=a.sources.map(([name,url])=>{if(new URL(url).protocol!=='https:')throw new Error('Non HTTPS source');return '<li><a href="'+href(url)+'">'+e(name)+' <span aria-hidden="true">↗</span></a></li>'}).join('');
 const others=articles.filter(b=>b.id!==a.id).map(b=>{const p=art.find(f=>f.city===b.id);return '<a class="related-card" href="/guides/'+e(b.id)+'/"><img src="'+href(p.small)+'" alt="" width="1000" height="563" loading="lazy"><span>'+e(b.city)+'</span></a>'}).join('');
 const planHref='/?city='+encodeURIComponent(a.id)+'#/prepare';
 const body='<main class="article-page"><div class="catalog-hero article-hero"><a class="back-guides" href="/guides/">← Все путеводители</a><p class="catalog-kicker">ПУТЕВОДИТЕЛЬ · '+e(a.city.toUpperCase())+'</p><h1>'+e(heading(a))+'</h1><p class="catalog-lead article-lead">'+e(a.intro)+'</p><div class="article-tags">'+c.tags.map(t=>'<span>'+e(t)+'</span>').join('')+'</div>'+g.toolbar+'</div><div class="article-layout"><article class="article-content"><figure class="article-painting"><img src="'+href(second.src)+'" srcset="'+href(second.small)+' 1000w, '+href(second.src)+' 1672w" sizes="(max-width:700px) 90vw, 850px" alt="'+e(a.city+' — '+second.description)+'" width="1672" height="941" loading="lazy"><figcaption>Художественная интерпретация · '+e(second.description)+'</figcaption></figure>'+sections+'<section id="before-travel" class="article-section travel-note"><h2>Перед поездкой</h2><p>Это редакционная подборка идей, а не сформированный маршрут и не проверка актуальной открытости и цен. Уточните режим работы, доступность, билеты и правила посещения на официальных сайтах перед выездом.</p></section><section id="sources" class="article-section"><h2>Полезные источники</h2><ul class="source-list">'+sources+'</ul></section></article><aside class="article-sidebar"><nav class="article-toc article-panel" aria-label="Содержание статьи"><h2>В этой статье</h2><ol>'+toc+'<li><a href="#before-travel">Перед поездкой</a></li><li><a href="#sources">Полезные источники</a></li></ol></nav><div class="article-panel planning-panel"><span class="section-kicker">ШТУРМАН</span><h2>Спланируй своё путешествие</h2><p>Укажи даты, интересы и бюджет. Маршрут можно подготовить самостоятельно или с помощью ИИ.</p><a class="article-cta" href="'+href(planHref)+'">Спланировать поездку <span aria-hidden="true">→</span></a>'+(demo?'<a class="article-demo" href="/#/demo/'+e(a.id)+'">Попробовать демо без регистрации</a><small>В демо — учебные данные.</small>':'')+'</div></aside></div><section class="catalog-section related-section"><div class="catalog-section-head"><div><p class="section-kicker">ВДОХНОВЕНИЕ</p><h2>Другие направления</h2></div><a class="all-guides" href="/guides/">Все города →</a></div><div class="related-grid">'+others+'</div></section></main>';
 await write('/guides/'+a.id+'/',page({title:heading(a),description,route:'/guides/'+a.id+'/',image:first.src,backdrop:g.backdrop,structured:{'@context':'https://schema.org','@type':'Article',headline:heading(a),description,inLanguage:'ru',image:publicUrl(first.src),author:{'@type':'Organization',name:'Штурман ИИ'},publisher:{'@type':'Organization',name:'Штурман ИИ'}},body}));
}
// Real licensed photos are retained only in the separate route drafts. If those
// assets exist locally, keep their credit page available; articles use our paintings.
const photoSources=[];
for(const folder of ['cities','places']){
 try{photoSources.push(...JSON.parse(await fs.readFile(path.join(root,'public',folder,'credits.json'),'utf8')))}catch(err){if(err.code!=='ENOENT')throw err;}
}
if(photoSources.length){
 const g=gallery(null);
 const cards=photoSources.map(p=>'<article class="catalog-card"><div class="card-image"><img src="'+href(p.small)+'" alt="'+e(p.description)+'" loading="lazy"></div><div class="card-copy"><h2>'+e(p.description)+'</h2><p>'+e(p.title)+' · '+e(p.author)+'</p><p><a href="'+href(p.source)+'">Оригинал</a> · <a href="'+href(p.licenseUrl)+'">'+e(p.license)+'</a></p><p>'+e(p.transform)+'</p></div></article>').join('');
 await write('/photo-credits.html',page({title:'Фотографии и лицензии',description:'Атрибуция лицензированных фотографий в маршрутах.',route:'/photo-credits.html',backdrop:g.backdrop,body:'<main><div class="catalog-hero"><h1>Фотографии и лицензии</h1>'+g.toolbar+'</div><section class="catalog-section"><div class="catalog-grid">'+cards+'</div></section></main>'}));
}
const homepage=path.join(dist,'index.html');
let home=await fs.readFile(homepage,'utf8');
if(origin)home=home.replace('</head>','<link rel="canonical" href="'+href(publicUrl('/'))+'"></head>');
else home=home.replace('</head>','<meta name="robots" content="noindex,nofollow"></head>');
await fs.writeFile(homepage,home);
const result=await buildGuideCatalog({dist,publicOrigin:env});
const routes=['/','/guides/',...articles.map(a=>'/guides/'+a.id+'/')];
if(origin){
 await write('/sitemap.xml','<?xml version="1.0" encoding="UTF-8"?><urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">'+routes.map(r=>'<url><loc>'+e(publicUrl(r))+'</loc></url>').join('')+'</urlset>');
 await write('/robots.txt','User-agent: *\nDisallow: /api/\nDisallow: /ops/\nSitemap: '+publicUrl('/sitemap.xml')+'\n');
}else await write('/robots.txt','User-agent: *\nDisallow: /\n');
console.log('Generated',articles.length,'static articles and',result.cities,'city catalog entries.',origin?'Public indexing enabled':'Preview: indexing disabled');
