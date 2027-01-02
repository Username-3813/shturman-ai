import test from 'node:test';
import assert from 'node:assert/strict';
import {emptyPreferences,preferencesFrom,travelerProfileFrom,saveBody,deletionPath,refreshRequired,equalPreferences,profilePath} from '../src/traveler-profile-model.ts';
const id='12345678-1234-1234-1234-123456789abc',date='2027-01-01T10:00:00Z';
test('memory starts empty and never invents preferences or AI consent',()=>{
 const empty=travelerProfileFrom({saved:false,revision:null,allowAi:false,consentVersion:null,consentedAt:null,aiConsentedAt:null,updatedAt:null,preferences:null});
 assert.deepEqual(empty.preferences,emptyPreferences());assert.equal(empty.allowAi,false);
 assert.throws(()=>travelerProfileFrom({saved:false,allowAi:true}));
 assert.throws(()=>travelerProfileFrom({saved:false,allowAi:false,revision:id}));
});
test('all Swagger fields, minute precision and explicit false survive complete replacement',()=>{
 const p={favoriteCategories:['MUSEUMS'],dislikedCategories:['SHOPPING'],pace:'SLOW',transportPreference:'WALK',maxDailyWalkingKm:8,maxContinuousWalkingMinutes:45,preferredDayStart:'09:00:00',preferredDayEnd:'19:00:00',foodPreferences:['LOCAL_CUISINE'],spendingLevel:'ECONOMY',preferFreeEvents:false};
 const result=travelerProfileFrom({saved:true,revision:id,allowAi:false,consentVersion:'1',consentedAt:date,aiConsentedAt:null,updatedAt:date,preferences:p});
 assert.equal(result.preferences.preferredDayStart,'09:00');assert.equal(result.preferences.preferFreeEvents,false);
 assert.deepEqual(saveBody(id,true,false,result.preferences),{expectedRevision:id,consentToStore:true,allowAi:false,preferences:{...p,preferredDayStart:'09:00',preferredDayEnd:'19:00'}});
 assert.equal(equalPreferences(result.preferences,preferencesFrom({...p})),true);
});
test('restrict profile pace to backend accepted enum; reject invalid bounds, conflicts and duplicates',()=>{
 for(const bad of [{pace:'INDIVIDUAL'},{pace:'FAST'},{maxDailyWalkingKm:0},{maxDailyWalkingKm:51},{maxContinuousWalkingMinutes:241},{maxContinuousWalkingMinutes:5.5},{favoriteCategories:['MUSEUMS','MUSEUMS']},{favoriteCategories:['MUSEUMS'],dislikedCategories:['MUSEUMS']},{preferredDayStart:'12:00',preferredDayEnd:'09:00'},{preferredDayStart:'08:15:12'},{preferredDayStart:'25:00'},{foodPreferences:['UNKNOWN']},{preferFreeEvents:'false'},{favoriteCategories:['HISTORY','MUSEUMS','ARCHITECTURE','NATURE','PARKS','ART','FAMILY','FOOD','EVENTS']}])assert.throws(()=>preferencesFrom({...emptyPreferences(),...bad}));
 assert.equal(preferencesFrom({maxDailyWalkingKm:50,maxContinuousWalkingMinutes:240}).maxDailyWalkingKm,50);
 assert.equal(preferencesFrom({maxDailyWalkingKm:1,maxContinuousWalkingMinutes:5}).maxContinuousWalkingMinutes,5);
});
test('explicit storage consent, separate AI toggle, valid revisions and uncertain outcomes',()=>{
 assert.throws(()=>saveBody(null,false,false,emptyPreferences()));
 assert.throws(()=>saveBody('bad',true,true,emptyPreferences()));
 assert.equal(saveBody(null,true,false,emptyPreferences()).allowAi,false);
 assert.equal(saveBody(id,true,true,emptyPreferences()).expectedRevision,id);
 assert.equal(deletionPath(id),profilePath+'?expectedRevision='+id);
 assert.throws(()=>deletionPath(null));assert.throws(()=>deletionPath('../delete'));
 for(const status of [0,null,409,500,503])assert.equal(refreshRequired(status),true);
 assert.equal(refreshRequired(400),false);
 assert.throws(()=>travelerProfileFrom({saved:true,revision:id,allowAi:true,consentVersion:'1',consentedAt:date,updatedAt:date,aiConsentedAt:null,preferences:{}}));
});

import {readFileSync} from 'node:fs';
test('favorites are in the personal cabinet only, not duplicated in global headers',()=>{
 for(const page of ['home-page','traveler-profile-page','limits-page','trips-page','preparation-page','itinerary-page','profile-page','favorite-routes','public-route-catalog','public-route-detail','login-page','registration-page','password-recovery-page']){
   const source=readFileSync(new URL('../src/'+page+'.tsx',import.meta.url),'utf8');
   const header=source.match(/<header className="home-header"[\s\S]*?<\/header>/)?.[0];
   assert.ok(header,page+' header');assert.doesNotMatch(header,/>Избранное<|href="#\/favorites"/,page);
 }
 const model=readFileSync(new URL('../src/account-navigation-model.ts',import.meta.url),'utf8');
 assert.match(model,/id:"favorites",label:"Избранное",href:"#\/favorites",ready:true/);
});