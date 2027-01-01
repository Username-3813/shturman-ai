import test from 'node:test';
import assert from 'node:assert/strict';
import {blank,toFields,fromFields,complete,validateMessage,preparationFrom,copyDefaults,tripIdFrom} from '../src/preparation-model.ts';
import {emptyPreferences} from '../src/traveler-profile-model.ts';
const id='12345678-1234-1234-1234-123456789abc';
const base={...blank,city:'Казань',startDate:'2027-05-10',endDate:'2027-05-12',budget:'0',adultsCount:'2',childrenCount:'0',interests:'музеи, архитектура',pace:'SLOW',transportPreference:'WALK',maxDailyWalkingKm:'8'};
const v=(patch={})=>({id,version:1,state:'OPEN',fields:toFields(base),searchHints:[],questions:[],readyToConfirm:true,mode:'MANUAL',createdTripId:null,expiresAt:'2027-01-02T18:00:00Z',...patch});
test('manual fields preserve zero, no children, optional values and exact enums',()=>{
 const f=toFields(base);assert.equal(f.budget,0);assert.equal(f.childrenCount,0);assert.deepEqual(fromFields(f),base);assert.equal(complete(f),true);assert.equal(toFields(blank).budget,null);assert.equal(toFields(blank).childrenCount,null);assert.equal(complete(toFields(blank)),false);
});
test('date and group readiness distinct from allowing incomplete draft saves',()=>{
 assert.equal(complete(toFields({...base,endDate:'2027-05-10'})),true);assert.equal(complete(toFields({...base,endDate:'2027-05-23'})),true);assert.equal(complete(toFields({...base,endDate:'2027-05-24'})),false);assert.equal(complete(toFields({...base,endDate:'2027-05-09'})),false);assert.equal(complete(toFields({...base,adultsCount:'20',childrenCount:'1'})),false);
});
test('server restrictions on field types, dates, scale, size, sensitive data',()=>{
 for(const patch of [{city:'Москва 123'},{city:'Москва ул. Ленина'},{budget:'0.001'},{budget:'-1'},{budget:'10000000000'},{adultsCount:'0'},{childrenCount:'20'},{childrenCount:'1.2'},{pace:'INDIVIDUAL'},{transportPreference:'FLY'},{maxDailyWalkingKm:'51'},{startDate:'2027-02-30'},{interests:'x'.repeat(51)}])assert.throws(()=>toFields({...base,...patch}));
});
test('message requires valid text and blocks obvious private data before transmission',()=>{
 assert.equal(validateMessage('  Казань, три дня\nмузеи  '),'Казань, три дня\nмузеи');assert.throws(()=>validateMessage(''));assert.throws(()=>validateMessage('x'.repeat(2001)));for(const m of ['пароль: secret','user@example.com','+7 999 123 45 67','улица Ленина','https://example.com'])assert.throws(()=>validateMessage(m));
});
test('server view preserves unanswered questions and search hints, prevents invented readiness',()=>{
 const f=preparationFrom(v({searchHints:[{kind:'CATEGORY',text:'музеи',category:'museum',interests:['история']}]}),id);assert.equal(f.readyToConfirm,true);assert.equal(f.searchHints[0].text,'музеи');assert.equal(preparationFrom(v({questions:['REVIEW_UNRESOLVED_REQUIREMENTS'],readyToConfirm:false,mode:'MANUAL_AI_UNAVAILABLE'})).readyToConfirm,false);assert.throws(()=>preparationFrom(v({questions:['CITY_REQUIRED']})));assert.throws(()=>preparationFrom(v({fields:toFields(blank)})));assert.throws(()=>preparationFrom(v({id:'invalid'})));assert.throws(()=>preparationFrom(v({state:'CREATED',readyToConfirm:false})));assert.equal(preparationFrom(v({state:'CREATED',readyToConfirm:false,createdTripId:5,fields:toFields(blank)})).createdTripId,5);assert.equal(tripIdFrom({tripId:1}).tripId,1);
});
test('explicit profile copy only fills missing supported fields, not personal AI permission',()=>{
 const p={...emptyPreferences(),favoriteCategories:['MUSEUMS'],pace:'INTENSE',transportPreference:'TAXI',maxDailyWalkingKm:9};const copied=copyDefaults({...blank,city:'Москва',budget:'0',pace:'SLOW'},p);assert.equal(copied.city,'Москва');assert.equal(copied.budget,'0');assert.equal(copied.pace,'SLOW');assert.equal(copied.interests,'Музеи');assert.equal(copied.transportPreference,'TAXI');assert.equal(copied.maxDailyWalkingKm,'9');assert.equal(copyDefaults(base,p).interests,base.interests);assert.equal('allowAi' in copied,false);
});
