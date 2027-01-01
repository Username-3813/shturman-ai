import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import {execFileSync} from 'node:child_process';
const guides=JSON.parse(await fs.readFile(new URL('../content/guides.json',import.meta.url),'utf8'));
const catalog=JSON.parse(await fs.readFile(new URL('../content/guide-catalog.json',import.meta.url),'utf8'));
test('every catalog city has an original article, sections and HTTPS sources',()=>{
 assert.equal(guides.length,10);
 assert.deepEqual(guides.map(a=>a.id),catalog.map(c=>c.id));
 assert.equal(new Set(guides.map(a=>a.intro)).size,10);
 for(const a of guides){
  assert.ok(a.sections.length>=4);assert.ok(a.sources.length>=1);
  assert.ok(a.sources.every(([name,url])=>name&&new URL(url).protocol==='https:'));
 }
});
test('build emits all ten complete static articles with selected-city paintings and verified links',async()=>{
 const root=await fs.mkdtemp(path.join(os.tmpdir(),'shturman-guide-article-test-'));
 try{
  for(const mode of ['preview','public']){
   const dir=path.join(root,mode);await fs.mkdir(dir);await fs.writeFile(path.join(dir,'index.html'),'<!doctype html><html><head><title>Home</title></head><body></body></html>');
   const env={...process.env,SHTURMAN_GUIDE_OUTPUT:dir};
   delete env.SHTURMAN_PUBLIC_ORIGIN;if(mode==='public')env.SHTURMAN_PUBLIC_ORIGIN='https://shturman-ai.ru';
   execFileSync(process.execPath,['scripts/build-guides.mjs'],{env,stdio:'pipe'});
   const index=await fs.readFile(path.join(dir,'guides','index.html'),'utf8');
   assert.equal((index.match(/class="read-guide"/g)||[]).length,10);assert.doesNotMatch(index,/Статья готовится/);
   const home=await fs.readFile(path.join(dir,'index.html'),'utf8');
   const robots=await fs.readFile(path.join(dir,'robots.txt'),'utf8');
   for(const a of guides){
    assert.ok(index.includes('/guides/'+a.id+'/'));
    const html=await fs.readFile(path.join(dir,'guides',a.id,'index.html'),'utf8');
    assert.ok(html.includes('Куда сходить и что посмотреть '+a.where));
    assert.ok(html.includes('<meta name="description"'));
    assert.equal((html.match(/<h1>/g)||[]).length,1);
    assert.ok(html.includes('href="/?city='+a.id+'#/prepare"'));
    if(['spb','kazan','sochi','samara','moscow'].includes(a.id))assert.ok(html.includes('/#/demo/'+a.id));else assert.doesNotMatch(html,/href="\/#\/demo\//);
    assert.ok(html.includes(a.sections[0][0]));
    assert.ok(html.includes('href="#section-1"'));
    assert.doesNotMatch(html,/AI-иллюстрация|href="\/photo-credits.html"/);
    assert.ok(html.includes('/art/'+a.id+'-1.webp'));assert.ok(html.includes('/art/'+a.id+'-2.webp'));
    // Only two frames belonging to this city appear in the decorative gallery.
    const data=html.match(/data-gallery="([^"]+)"/)[1].replaceAll('&quot;','"').replaceAll('&amp;','&');
    const frames=JSON.parse(data);assert.equal(frames.length,2);assert.ok(frames.every(f=>f.city===a.id));
    assert.ok(html.includes(a.sources[0][1].replaceAll('&','&amp;')));
    if(mode==='public'){
     assert.ok(html.includes('<link rel="canonical" href="https://shturman-ai.ru/guides/'+a.id+'/">'));
     assert.match(html,/application\/ld\+json/);assert.doesNotMatch(html,/noindex/);
    }else assert.match(html,/noindex,nofollow/);
   }
   if(mode==='public'){
    assert.match(home,/rel="canonical" href="https:\/\/shturman-ai\.ru\/"/);
    assert.match(robots,/Sitemap: https:\/\/shturman-ai\.ru\/sitemap\.xml/);
    const sitemap=await fs.readFile(path.join(dir,'sitemap.xml'),'utf8');
    assert.equal((sitemap.match(/<loc>/g)||[]).length,12);
    assert.doesNotMatch(sitemap,/#|\/api\/|\/profile|photo-credits/);
   }else{
    assert.match(home,/noindex,nofollow/);assert.match(robots,/Disallow: \//);
    await assert.rejects(fs.stat(path.join(dir,'sitemap.xml')));
   }
  }
 }finally{await fs.rm(root,{recursive:true,force:true})}
});
