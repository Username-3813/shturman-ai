import test from 'node:test';
import assert from 'node:assert/strict';
import {validateDetail,validateCard,validateReport,copyDefaults,buildCopyBody,validateCopyResult,buildReport,publicRoutePath,validReturnPath,canReplayCopy,copyKey} from '../src/public-route-detail-model.ts';
const id='12345678-1234-1234-1234-123456789abc';
const card={id,title:'Учебный маршрут',description:'Изолированный пример',city:'Казань',durationDays:3,attractionCount:5,estimatedBudgetPerPerson:null,budgetCompleteness:0,currency:'RUB',pace:'SLOW',season:'SUMMER',groupKind:'FAMILY',familySuitable:true,categories:['FAMILY'],coverUrl:null,publishedAt:'2027-01-01T10:00:00Z',rating:null,ratingCount:0,favoriteCount:0,favorite:false,myRating:null};
const place={dgisId:'fixture-only',name:'Учебное место',type:'ATTRACTION'};
test('public detail keeps actual days, order and empty day, does not synthesize missing places',()=>{
 const v=validateDetail({card,days:[{dayNumber:1,places:[place]},{dayNumber:2,places:[]}]},id);
 assert.equal(v.days.length,2);assert.equal(v.days[1].places.length,0);assert.equal(v.days[0].places[0].name,place.name);
 assert.throws(()=>validateDetail({card,days:[{dayNumber:1,places:[]},{dayNumber:1,places:[]}]},id));
 assert.throws(()=>validateDetail({card,days:[{dayNumber:4,places:[]}]},id));
 assert.throws(()=>validateDetail({card,days:[{dayNumber:1,places:[{...place,dgisId:''}]}]},id));
 assert.throws(()=>validateCard(card,'ffffffff-ffff-ffff-ffff-ffffffffffff'));
});
test('copy is explicit and validates dates, decimal zero, adult and child counts, profile and transport',()=>{
 const f={...copyDefaults(card),startDate:'2027-05-10',endDate:'2027-05-12',budget:'0',adultsCount:'2',childrenCount:'0',pace:'MODERATE',interests:'музеи, парки, музеи',transportPreference:'WALK',applyTravelerProfileDefaults:true,maxDailyWalkingKm:'3'};
 const b=buildCopyBody(f);
 assert.equal(b.budget,0);assert.equal(b.childrenCount,0);assert.equal(b.adultsCount,2);assert.equal(b.applyTravelerProfileDefaults,true);assert.deepEqual(b.interests,['музеи','парки']);assert.equal(b.transportPreference,'WALK');assert.equal(b.maxDailyWalkingKm,3);
 for(const bad of [{budget:''},{budget:'-1'},{budget:'1.234'},{startDate:'2027-02-31'},{endDate:'2027-06-01'},{adultsCount:'0'},{adultsCount:'20',childrenCount:'1'},{transportPreference:'BOGUS'},{maxDailyWalkingKm:'51'}])assert.throws(()=>buildCopyBody({...f,...bad}));
 assert.throws(()=>buildCopyBody(copyDefaults(card)));
 assert.equal(validateCopyResult({tripId:1,routeVersion:0}).tripId,1);
 assert.throws(()=>validateCopyResult({tripId:0,routeVersion:0}));
});
test('report reasons are from Swagger, optional details cannot leak control characters or exceed limit',()=>{
 assert.deepEqual(buildReport('OTHER','  '),{reason:'OTHER',details:null});
 assert.deepEqual(buildReport('INACCURATE','Проверка'),{reason:'INACCURATE',details:'Проверка'});
 assert.throws(()=>buildReport('WRONG',''));assert.throws(()=>buildReport('OTHER','x'.repeat(501)));
 const r={id:'11111111-2222-3333-4444-555555555555',publicationId:id,reason:'OTHER',details:null,status:'OPEN',createdAt:'2027-01-01T10:00:00Z',decidedAt:null};
 assert.equal(validateReport(r,id).status,'OPEN');assert.throws(()=>validateReport({...r,publicationId:'ffffffff-ffff-ffff-ffff-ffffffffffff'},id));
});
test('return address and request path accept only publication UUID and lock replay to 23 hours',()=>{
 assert.equal(publicRoutePath(id),'/api/v1/public-routes/'+id);assert.throws(()=>publicRoutePath('../ops'));
 assert.equal(validReturnPath('/routes/'+id),'/routes/'+id);assert.equal(validReturnPath('//evil.example'),null);assert.equal(validReturnPath('/routes/'+id+'?next=https://evil.example'),null);
 const a={key:id,createdAt:100,body:{}};
 assert.equal(canReplayCopy(a,100),true);assert.equal(canReplayCopy(a,100+22*3600000),true);assert.equal(canReplayCopy(a,100+23*3600000),false);
 assert.equal(copyKey(id),'shturman-public-copy:'+id);
});
