import test from 'node:test';
import assert from 'node:assert/strict';
import {recoveryConfig,recoveryRequest,recoveryConfirm,resetTokenFromHash,recoveryError,neutralMailMessage} from '../src/password-recovery-model.ts';
const proof='a'.repeat(43);
test('password recovery requires server-enabled configuration and CAPTCHA for request',()=>{
 assert.equal(recoveryConfig({enabled:false,captchaSiteKey:''}).enabled,false);
 assert.throws(()=>recoveryConfig({enabled:true,captchaSiteKey:''}));
 assert.deepEqual(recoveryRequest(' test@example.invalid ','captcha-proof'),{email:'test@example.invalid',captchaToken:'captcha-proof'});
 for(const args of [['test@example.invalid',''],['not-an-email','proof'],['a@b','x'.repeat(4097)]])assert.throws(()=>recoveryRequest(...args));
});
test('email link accepts only exact opaque proof in correct hash route',()=>{
 assert.equal(resetTokenFromHash('#/reset-password?token='+proof),proof);
 for(const hash of ['#/reset-password','#/reset-password?token=abc','#/reset-password?token='+proof+'&token='+proof,'#/password-recovery?token='+proof,'#/reset-password?token='+proof+'!'])assert.equal(resetTokenFromHash(hash),null);
});
test('reset confirmation validates same password rules and emits only backend contract',()=>{
 assert.deepEqual(recoveryConfirm(proof,'Пароль123','Пароль123'),{token:proof,newPassword:'Пароль123'});
 assert.throws(()=>recoveryConfirm(proof,'Password1','Password2'));
 assert.throws(()=>recoveryConfirm(proof,'Я'.repeat(36)+'1','Я'.repeat(36)+'1'));
});
test('request notice never reveals account existence and uncertain reset cannot auto-replay',()=>{
 assert.match(neutralMailMessage,/Если адрес подтверждён/);
 assert.equal(recoveryError(400,true).invalidLink,true);
 assert.equal(recoveryError(400,false).invalidLink,false);
 assert.equal(recoveryError(0,true).uncertain,true);
 assert.equal(recoveryError(503,false).uncertain,true);
 assert.match(recoveryError(429,true,25).message,/25 с/);
});
