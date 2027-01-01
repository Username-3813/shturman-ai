import test from 'node:test';
import assert from 'node:assert/strict';
import {profileFrom,sessionsFrom,deletionPreviewFrom,nameBody,passwordBody,deletionBody,sessionPath,riskConfig,riskProof,uncertainStatus} from '../src/profile-model.ts';
const id='12345678-1234-1234-1234-123456789abc',date='2027-01-01T10:00:00Z';
test('profile and own session contracts preserve role, verified flag and timestamps',()=>{
 const p={id:1,email:'test@example.invalid',emailVerified:true,fullName:'Учебный',role:'USER'};
 assert.deepEqual(profileFrom(p),p);assert.throws(()=>profileFrom({...p,role:'FAKE'}));
 const s={id,createdAt:date,lastRefreshedAt:date,expiresAt:date,absoluteExpiresAt:date,current:true};
 assert.deepEqual(sessionsFrom([s]),[s]);assert.throws(()=>sessionsFrom([s,s]));assert.throws(()=>sessionsFrom([{...s,expiresAt:'invalid'}]));assert.equal(sessionPath(id),'/api/v1/auth/sessions/'+id);assert.throws(()=>sessionPath('../logout-all'));
});
test('name and password edits validate and emit only intended fields',()=>{
 assert.deepEqual(nameBody(' Иван '),{fullName:'Иван'});
 assert.deepEqual(passwordBody(' old ','Пароль123','Пароль123'),{currentPassword:' old ',newPassword:'Пароль123'});
 assert.throws(()=>nameBody(' '));assert.throws(()=>passwordBody('old','Пароль123','different'));assert.throws(()=>passwordBody('Я'.repeat(37),'Password1','Password1'));
});
test('irreversible account deletion requires real preview, password and both confirmations',()=>{
 const preview={ownedTrips:2,sharedOwnedTrips:1,otherTrips:3,exports:4};
 assert.deepEqual(deletionPreviewFrom(preview),preview);assert.throws(()=>deletionPreviewFrom({...preview,sharedOwnedTrips:3}));
 assert.deepEqual(deletionBody('Password1',true,true),{currentPassword:'Password1',confirm:true,deleteOwnedTrips:true});
 for(const args of [['Password1',true,false],['Password1',false,true],['',true,true]])assert.throws(()=>deletionBody(...args));
});
test('risk config and proof fail closed and unknown critical result is not success',()=>{
 assert.deepEqual(riskConfig({captchaSiteKey:''}),{siteKey:''});assert.throws(()=>riskConfig({}));
 assert.throws(()=>riskProof(''));assert.deepEqual(riskProof('proof'),{token:'proof'});
 assert.equal(uncertainStatus(0),true);assert.equal(uncertainStatus(503),true);assert.equal(uncertainStatus(400),false);
});
import {accountNavigation} from '../src/account-navigation-model.ts';
test('unified personal cabinet links only implemented user sections',()=>{
 const profile=accountNavigation('profile'),favorites=accountNavigation('favorites');
 assert.equal(profile.filter(s=>s.active).length,1);assert.equal(profile.find(s=>s.active).link,'#/profile');
 assert.equal(favorites.find(s=>s.active).link,'#/favorites');
 assert.deepEqual(profile.filter(s=>s.link).map(s=>s.id),['profile','trips','favorites','preferences','limits']);
 assert.equal(profile.filter(s=>!s.ready).every(s=>s.link===null),true);
 assert.equal(new Set(profile.map(s=>s.id)).size,profile.length);
});
