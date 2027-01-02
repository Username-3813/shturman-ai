import test from 'node:test';
import assert from 'node:assert/strict';
import {loginBody,loginError,safeReturnPath} from '../src/login-model.ts';
const id='12345678-1234-1234-1234-123456789abc';
test('login validates actual request limits without truncating or trimming the password',()=>{
 assert.deepEqual(loginBody(' reader@example.invalid ',' abc '),{email:'reader@example.invalid',password:' abc '});
 assert.equal(loginBody('a@b','x'.repeat(200)).password.length,200);
 for(const args of [['wrong','x'],['a@b',' '],['a@b','x'.repeat(201)],['a'.repeat(254)+'@b','x']])assert.throws(()=>loginBody(...args));
});
test('only known internal application destinations are accepted',()=>{
 for(const route of ['/favorites','/trips','/trips/10','/trips/10/overview','/profile','/preferences','/limits','/prepare','/verify-email','/routes/'+id,'/prepare/'+id])assert.equal(safeReturnPath(route),route);
 for(const route of ['//evil.example','https://evil.example','/routes/../login','/trips?x=3','/trips/0','/trips/-1','/login','/favorites#foo','/\\evil.example','/routes/'+id+'/extra',null])assert.equal(safeReturnPath(route),null);
});
test('login failures avoid account enumeration and uncertain mutations require an explicit session check',()=>{
 assert.match(loginError(401).message,/email и пароль/);
 assert.equal(loginError(401).uncertain,false);
 assert.match(loginError(429,15).message,/15 с/);
 assert.equal(loginError(403).uncertain,false);
 for(const status of [0,null,500,502,503])assert.equal(loginError(status).uncertain,true);
});
