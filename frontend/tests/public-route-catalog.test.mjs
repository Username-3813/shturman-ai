import test from 'node:test';
import assert from 'node:assert/strict';
import {catalogQuery,defaultFilters,validatePage,budgetLabel,fetchPublicRoutes,CatalogError} from '../src/public-routes-api.ts';
const f=(extra={})=>({...defaultFilters,...extra});
const card={id:'12345678-1234-1234-1234-123456789abc',title:'Учебный маршрут',description:'Изолированный пример',city:'Казань',durationDays:3,attractionCount:5,estimatedBudgetPerPerson:null,budgetCompleteness:0,currency:'RUB',pace:'SLOW',season:'SUMMER',groupKind:'FAMILY',familySuitable:true,categories:['FAMILY'],coverUrl:null,publishedAt:'2027-01-01T10:00:00Z',rating:null,ratingCount:0,favoriteCount:0,favorite:false,myRating:null};
test('catalog maps every Swagger query including explicit false, zero, pagination and decimals',()=>{
 const p=catalogQuery(f({q:' Семья ',city:'Казань',minDays:'2',maxDays:'4',maxBudget:'0',category:'MUSEUMS',pace:'SLOW',season:'WINTER',groupKind:'FAMILY',familySuitable:'false',minRating:'4,25',sort:'RATING',size:'12'}),1);
 assert.deepEqual(Object.fromEntries(p),{page:'1',size:'12',sort:'RATING',q:'Семья',city:'Казань',minDays:'2',maxDays:'4',maxBudget:'0',category:'MUSEUMS',pace:'SLOW',season:'WINTER',groupKind:'FAMILY',familySuitable:'false',minRating:'4.25'});
 assert.deepEqual(Object.fromEntries(catalogQuery(defaultFilters)),{page:'0',size:'6',sort:'NEWEST'});
});
test('catalog rejects invalid bounds, enums, unknown filter values and invalid page',()=>{
 for(const bad of [{minDays:'8',maxDays:'3'},{minDays:'0'},{maxDays:'15'},{maxBudget:'-1'},{maxBudget:'1.234'},{minRating:'0'},{minRating:'5.01'},{familySuitable:'1'},{category:'BOGUS'},{sort:' toString'},{size:'51'},{q:'a'.repeat(121)}])assert.throws(()=>catalogQuery(f(bad)));
 assert.throws(()=>catalogQuery(defaultFilters,1001));
});
test('page uses server page and hasNext, rejects malformed or duplicated cards',()=>{
 const p=validatePage({content:[card],page:2,size:6,hasNext:false},2,6);assert.equal(p.page,2);assert.equal(p.content[0].estimatedBudgetPerPerson,null);
 assert.throws(()=>validatePage({content:[card],number:2,size:6,hasNext:false},2,6));
 assert.throws(()=>validatePage({content:[card,card],page:2,size:6,hasNext:false},2,6));
 assert.throws(()=>validatePage({content:[{...card,estimatedBudgetPerPerson:-1}],page:2,size:6,hasNext:false},2,6));
});
test('missing budget stays unknown, zero is zero, cost per person is explicit',()=>{
 assert.equal(budgetLabel(card),'Бюджет не рассчитан');
 assert.equal(budgetLabel({...card,estimatedBudgetPerPerson:0}),'0 ₽ / чел.');
 assert.match(budgetLabel({...card,estimatedBudgetPerPerson:124.5}),/124,5 ₽ \/ чел\./);
});
test('read-only public catalog makes GET only, without cookies, with abort signal',async t=>{
 const signal=new AbortController().signal;
 const mock=t.mock.method(globalThis,'fetch',async (url,options)=>{
  assert.equal(url,'/api/v1/public-routes?page=0&size=6&sort=NEWEST');
  assert.equal(options.method,'GET');assert.equal(options.credentials,'omit');assert.equal(options.cache,'no-store');assert.equal(options.signal,signal);
  return new Response(JSON.stringify({content:[card],page:0,size:6,hasNext:true}),{status:200});
 });
 const result=await fetchPublicRoutes(defaultFilters,0,signal);assert.equal(result.hasNext,true);assert.equal(mock.mock.callCount(),1);
});
test('disabled, rate-limited and malformed API responses are distinct from empty results',async t=>{
 const mock=t.mock.method(globalThis,'fetch',async()=>new Response(JSON.stringify({message:'Публичный каталог пока отключён'}),{status:503}));
 await assert.rejects(fetchPublicRoutes(defaultFilters),e=>e instanceof CatalogError&&e.kind==='disabled');
 mock.mock.mockImplementation(async()=>new Response(JSON.stringify({message:'limit'}),{status:429,headers:{'Retry-After':'7'}}));
 await assert.rejects(fetchPublicRoutes(defaultFilters),e=>e.kind==='rate'&&e.retryAfter===7);
 mock.mock.mockImplementation(async()=>new Response(JSON.stringify({content:[],number:0,size:6,hasNext:false}),{status:200}));
 await assert.rejects(fetchPublicRoutes(defaultFilters),e=>e.kind==='invalid');
 mock.mock.mockImplementation(async()=>new Response(JSON.stringify({content:[],page:0,size:6,hasNext:false}),{status:200}));
 assert.equal((await fetchPublicRoutes(defaultFilters)).content.length,0);
});
