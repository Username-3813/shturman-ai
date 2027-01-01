import test from 'node:test';
import assert from 'node:assert/strict';
import {tripId,tripPath,tripFrom,pageFrom,listPath,appendPage,inTab,actionsFor,actionBody,sameTrip,tripDays,budgetLabel,mutationNeedsRefresh,tripStatuses,sorts} from '../src/trips-model.ts';
const trip=(patch={})=>({id:1,title:"Учебная поездка",city:"Казань",cityTimezone:"Europe/Moscow",startDate:"2027-01-01",endDate:"2027-01-03",budget:0,currency:"RUB",peopleCount:3,adultsCount:2,childrenCount:1,pace:"MODERATE",transportPreference:null,budgetState:null,interests:[],status:"DRAFT",myRole:"OWNER",createdAt:"2026-12-30T12:00:00Z",updatedAt:"2026-12-30T12:00:00Z",version:0,arrivalTime:null,departureTime:null,maxDailyWalkingKm:10,restDays:[],...patch});
test('list contract uses page not number, only server sorts and sizes',()=>{
 for(const sort of Object.keys(sorts)){const q=new URL(listPath(0,6,sort),'http://localhost');assert.equal(q.searchParams.get('page'),'0');assert.equal(q.searchParams.get('size'),'6');assert.equal(q.searchParams.get('sort'),sort)}assert.throws(()=>listPath(-1,6,'title,asc'));assert.throws(()=>listPath(0,101,'title,asc'));assert.throws(()=>listPath(0,6,'status,asc'));assert.equal(tripPath('15'),'/api/v1/trips/15');for(const id of ['../users','0','9007199254740993',-1])assert.throws(()=>tripId(id));
});
test('real money zero, adults children, inclusive days, confirmed status and role',()=>{
 const t=tripFrom(trip());assert.equal(t.budget,0);assert.match(budgetLabel(t),/0/);assert.equal(tripDays(t),3);assert.equal(tripDays(tripFrom(trip({endDate:"2027-01-01"}))),1);assert.equal(t.childrenCount,1);assert.throws(()=>tripFrom(trip({status:'INVALID'})));assert.throws(()=>tripFrom(trip({myRole:null})));assert.equal(tripFrom(trip({myRole:null}),true).myRole,null);assert.throws(()=>tripFrom(trip({startDate:'2027-02-30'})));assert.throws(()=>tripFrom(trip({budget:null})));
});
test('server total, precise pagination and no duplicate or inconsistent append',()=>{
 const p=pageFrom({content:[trip(),trip({id:2})],page:0,size:2,totalElements:3,totalPages:2},0,2);const q=pageFrom({content:[trip({id:3})],page:1,size:2,totalElements:3,totalPages:2},1,2);assert.equal(appendPage(p,q).content.length,3);assert.throws(()=>appendPage(p,{...q,content:[trip()]}));assert.throws(()=>appendPage(p,{...q,totalElements:4}));assert.throws(()=>pageFrom({content:[trip()],number:0,size:2,totalElements:1,totalPages:1},0,2));assert.throws(()=>pageFrom({content:[],page:0,size:2,totalElements:2,totalPages:1},0,2));
});
test('archive and finished tabs classify by actual status not dates',()=>{
 for(const status of Object.keys(tripStatuses)){const t=tripFrom(trip({status}));assert.equal(inTab(t,'all'),true);assert.equal(inTab(t,'archived'),status==='ARCHIVED');assert.equal(inTab(t,'finished'),['COMPLETED','CANCELED'].includes(status));assert.equal(inTab(t,'current'),['DRAFT','PLANNING','READY','ACTIVE'].includes(status))}
});
test('owner only transitions exactly server rules; archive never restored',()=>{
 const expected={DRAFT:['rename','CANCELED','delete'],PLANNING:['rename','CANCELED','delete'],READY:['rename','ACTIVE','CANCELED','delete'],ACTIVE:['rename','COMPLETED','CANCELED','delete'],COMPLETED:['rename','ARCHIVED','CANCELED','delete'],CANCELED:['rename','ARCHIVED','delete'],ARCHIVED:['delete']};
 for(const [status,a] of Object.entries(expected)){assert.deepEqual(actionsFor(tripFrom(trip({status}))),a);assert.deepEqual(actionsFor(tripFrom(trip({status,myRole:'PARTICIPANT'}))),[])}
});
test('patch submits version and only explicit single action, separate archive delete',()=>{
 const t=tripFrom(trip({status:'READY',version:7}));assert.deepEqual(actionBody(t,'ACTIVE'),{version:7,status:'ACTIVE'});assert.deepEqual(actionBody(t,'rename','  Новое имя '),{version:7,title:'Новое имя'});assert.throws(()=>actionBody(t,'COMPLETED'));assert.throws(()=>actionBody(t,'rename',' '));assert.throws(()=>actionBody(t,'delete'));assert.throws(()=>actionBody(t,'ARCHIVED'));assert.throws(()=>actionBody({...t,myRole:'PARTICIPANT'},'ACTIVE'));assert.equal(sameTrip(t,{...t,version:8}),false);assert.equal(sameTrip(t,{...t,status:'ACTIVE'}),false);assert.equal(mutationNeedsRefresh(409),true);assert.equal(mutationNeedsRefresh(null),true);
});
