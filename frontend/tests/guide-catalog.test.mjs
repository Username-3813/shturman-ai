import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import {buildGuideCatalog} from '../scripts/build-guide-catalog.mjs';
import {cities} from '../src/city-data.ts';

test('catalog is crawlable HTML for all ten cities without inventing article URLs',async()=>{
 const dist=await fs.mkdtemp(path.join(os.tmpdir(),'shturman-catalog-'));
 try{
  await fs.mkdir(path.join(dist,'guides','spb'),{recursive:true});
  await fs.writeFile(path.join(dist,'guides','spb','index.html'),'<html>draft</html>');
  const res=await buildGuideCatalog({dist,publicOrigin:null});
  const html=await fs.readFile(path.join(dist,'guides','index.html'),'utf8');
  assert.equal(res.cities,10);assert.deepEqual(res.ready,['spb']);
  assert.match(html,/<h1>Путеводители по городам<\/h1>/);
  assert.match(html,/noindex,nofollow/);
  assert.equal((html.match(/<article class="catalog-card"/g)||[]).length,10);
  assert.equal((html.match(/class="read-guide"/g)||[]).length,1);
  assert.equal((html.match(/class="guide-pending"/g)||[]).length,9);
  for(const city of cities){assert.ok(html.includes('data-city="'+city.id+'"'));assert.ok(html.includes(city.name));}
  assert.ok(html.includes('href="/guides/spb/"'));
  assert.ok(!html.includes('href="/guides/vladivostok/"'));
  assert.ok(html.includes('Куда сходить и что посмотреть в Санкт-Петербурге'));
  assert.doesNotMatch(html,/Авторы фотографий|Источники фотографий|AI-иллюстрация/);
  assert.ok(html.includes('data-gallery='));
 }finally{await fs.rm(dist,{recursive:true,force:true})}
});
test('public catalog uses canonical only on explicit HTTPS origin; partial checkpoint has no fabricated article links',async()=>{
 const dist=await fs.mkdtemp(path.join(os.tmpdir(),'shturman-catalog-'));
 try{
  const result=await buildGuideCatalog({dist,publicOrigin:'https://shturman-ai.ru'});
  const html=await fs.readFile(path.join(dist,'guides','index.html'),'utf8');
  assert.equal(result.ready.length,0);
  assert.match(html,/rel="canonical" href="https:\/\/shturman-ai\.ru\/guides\/"/);
  assert.doesNotMatch(html,/class="read-guide"/);
  await assert.rejects(buildGuideCatalog({dist,publicOrigin:'http://example.invalid'}));
 }finally{await fs.rm(dist,{recursive:true,force:true})}
});
