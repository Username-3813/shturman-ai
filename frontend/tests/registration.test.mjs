import test from 'node:test';
import assert from 'node:assert/strict';
import {registrationBody,registrationConfig,emailStatus,emailCode,validPassword,registrationError,unavailableResult} from '../src/registration-model.ts';
test('registration configuration fails closed, no site key on disabled response',()=>{
 assert.deepEqual(registrationConfig({registrationEnabled:false,captchaSiteKey:'',emailVerificationRequired:true}),{registrationEnabled:false,captchaSiteKey:'',emailVerificationRequired:true});
 assert.throws(()=>registrationConfig({registrationEnabled:true,captchaSiteKey:'',emailVerificationRequired:true}));
 assert.throws(()=>registrationConfig({registrationEnabled:true,captchaSiteKey:'public',emailVerificationRequired:false}));
});
test('registration matches Swagger, BCrypt bytes and one-time captcha requirement',()=>{
 assert.equal(validPassword('Пароль123'),true);
 assert.equal(validPassword('Я'.repeat(36)+'1'),false);
 assert.equal(validPassword('abcdefgh'),false);
 assert.deepEqual(registrationBody(' Ирина ','test@example.invalid','Пароль123','Пароль123','proof'),{fullName:'Ирина',email:'test@example.invalid',password:'Пароль123',captchaToken:'proof'});
 assert.throws(()=>registrationBody('Ирина','a@b','Password1','Password2','proof'));
 assert.throws(()=>registrationBody('Ирина','a@b','Password1','Password1',''));
 assert.throws(()=>registrationBody('Ирина','a@b','Password1','Password1','x'.repeat(4097)));
});
test('email status is authoritative; code is exact 43-character opaque token',()=>{
 assert.deepEqual(emailStatus({id:1,email:'test@example.invalid',emailVerified:false}),{id:1,email:'test@example.invalid',emailVerified:false});
 assert.throws(()=>emailStatus({id:1,email:'test@example.invalid'}));
 assert.deepEqual(emailCode(' A'.trim()+ 'b'.repeat(42)),{token:'A'+'b'.repeat(42)});
 for(const code of ['123456','a'.repeat(42),'a'.repeat(44),'!'.repeat(43)])assert.throws(()=>emailCode(code));
});
test('no automatic replay of uncertain changes and rate limit information stays visible',()=>{
 assert.equal(unavailableResult(503),true);assert.equal(unavailableResult(0),true);assert.equal(unavailableResult(400),false);
 assert.match(registrationError(429,60),/60 с/);assert.match(registrationError(409),/Если он уже существует/);
});
