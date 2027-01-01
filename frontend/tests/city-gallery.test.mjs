import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import {cityId,sceneArt,cityCover,cities,guideCities} from '../src/city-data.ts';
const artwork=JSON.parse(await fs.readFile(new URL('../src/city-art.json',import.meta.url),'utf8'));
test('rotating home covers ten cities; selected city never borrows another city painting',()=>{
 assert.equal(sceneArt(null).length,20);
 assert.equal(new Set(sceneArt(null).slice(0,10).map(p=>p.city)).size,10);
 assert.equal(guideCities.length,5);
 for(const c of cities){assert.equal(cityId(c.name),c.id);assert.equal(sceneArt(c.id).length,2);assert.ok(sceneArt(c.id).every(p=>p.city===c.id));assert.equal(cityCover(c.name),sceneArt(c.id)[0].small);}
 assert.deepEqual(sceneArt('Неизвестный город'),[]);
 assert.equal(cityCover('Неизвестный город'),'/brand.svg');
});
test('artwork is local, high definition and distinguished from real photographs',async()=>{
 assert.equal(artwork.length,20);
 for(const p of artwork){
  assert.equal(p.kind,'AI_ART');assert.equal(p.width,1672);assert.equal(p.height,941);
  for(const name of [p.src,p.small]){
   assert.match(name,/^\/art\/[a-z]+-\d(-small)?\.webp$/);
   const img=await fs.readFile(new URL('../public'+name,import.meta.url));
   assert.equal(img.subarray(0,4).toString(),'RIFF');assert.equal(img.subarray(8,12).toString(),'WEBP');
  }
 }
});
