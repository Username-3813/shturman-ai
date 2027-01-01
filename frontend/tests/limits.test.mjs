import test from 'node:test';
import assert from 'node:assert/strict';
import {limitsFrom,quotaFrom,quotaTypes,meter,reserveInfo,quotaSummary,quotaWarning,russianAI,limitsPath} from '../src/limits-model.ts';
const day='2027-01-02T00:00:00Z',month='2027-02-01T00:00:00Z';
const quota=(type,patch={})=>({type,label:type==='AI_CHAT'?'AI-чат':type,usedDay:0,limitDay:5,remainingDay:5,usedMonth:null,limitMonth:null,remainingMonth:null,reserveRemaining:0,resetAtUtc:day,summary:'Осталось 5 из 5 за сутки',warnings:[],...patch});
const sample=()=>({resetAtLocal:'03:00 Europe/Moscow',resetAtUtc:day,travelReserveActive:false,quotas:quotaTypes.map(t=>t==='PUBLICATION'?quota(t,{limitDay:0,remainingDay:0,usedMonth:4,limitMonth:5,remainingMonth:1,resetAtUtc:month,summary:'Осталось 1 из 5 за месяц',warnings:['Месячный лимит публикаций: использовано 4 из 5']}):t==='AI_CHAT'?quota(t,{usedDay:5,remainingDay:0,usedMonth:8,limitMonth:10,remainingMonth:2,reserveRemaining:3,warnings:['Дневной лимит «AI-чат» исчерпан','Использовано 100% дневного лимита «AI-чат»']}):quota(t)),fullGeneration:{attemptsUsed:4,attemptsLimit:5,resultsApplied:1,activeReservations:0,occupiedResultSlots:2,resultLimit:2,legacyOccupiedSlots:1}});
test('limits endpoint and all 11 quota types; monthly null and zero preserved',()=>{
 const s=limitsFrom(sample());assert.equal(limitsPath,'/api/v1/limits');assert.equal(s.quotas.length,11);const p=s.quotas.find(q=>q.type==='PUBLICATION');assert.equal(p.limitDay,0);assert.equal(p.remainingMonth,1);assert.equal(p.resetAtUtc,month);assert.equal(s.quotas[0].limitMonth,null);assert.equal(s.resetAtUtc,day);assert.equal(s.resetAtLocal,'03:00 Europe/Moscow');
});
test('all warnings remain intact, Russian spelling only at display',()=>{
 const q=limitsFrom(sample()).quotas.find(q=>q.type==='AI_CHAT');assert.equal(q.warnings.length,2);assert.match(russianAI(q.warnings[0]),/ИИ-чат/);assert.match(q.warnings[0],/AI-чат/);assert.equal(russianAI('Штурман AI'),'Штурман ИИ');
});
test('day and month meters remain separate, 80 and 100 percent, zero and over-limit',()=>{
 assert.equal(meter(4,5,1).tone,'warning');assert.equal(meter(5,5,0).tone,'exhausted');assert.equal(meter(8,5,0).percent,100);assert.equal(meter(0,0,0).percent,null);assert.equal(meter(1,5,4).tone,'normal');const q=limitsFrom(sample()).quotas.find(q=>q.type==='AI_CHAT');assert.equal(q.remainingDay,0);assert.equal(q.remainingMonth,2);
});
test('reserve eligibility is independent from remaining reserve counter',()=>{
 const q=limitsFrom(sample()).quotas.find(q=>q.type==='AI_CHAT');assert.equal(reserveInfo(q,false).available,false);assert.equal(reserveInfo(q,true).available,true);assert.equal(reserveInfo({...q,reserveRemaining:0},true).available,false);assert.equal(reserveInfo(quota('FULL_GENERATION'),true),null);
});
test('generation reports attempts, results, active and previous slots separately',()=>{
 assert.deepEqual(limitsFrom(sample()).fullGeneration,sample().fullGeneration);assert.equal(meter(2,2,0).tone,'exhausted');assert.equal(meter(4,5,1).tone,'warning');
});
test('reject incomplete, duplicated or contradictory counters, keep future quota entries',()=>{
 const s=sample();assert.throws(()=>limitsFrom({...s,quotas:s.quotas.slice(1)}));assert.throws(()=>limitsFrom({...s,quotas:[...s.quotas,s.quotas[0]]}));assert.throws(()=>limitsFrom({...s,travelReserveActive:'false'}));assert.throws(()=>quotaFrom(quota('X',{remainingMonth:1})));assert.throws(()=>quotaFrom(quota('X',{remainingDay:3})));assert.throws(()=>quotaFrom(quota('X',{usedDay:-1})));assert.throws(()=>quotaFrom(quota('X',{resetAtUtc:'tomorrow'})));assert.throws(()=>quotaFrom(quota('X',{warnings:[null]})));assert.equal(limitsFrom({...s,quotas:[...s.quotas,quota('FUTURE')]}).quotas.length,12);
});

test("inactive or consumed reserve cannot be presented as spendable even when summary advertises it",()=>{
 const q={...limitsFrom(sample()).quotas.find(q=>q.type==="AI_CHAT"),summary:"Суточный лимит исчерпан, доступен резерв: 3"}; const w="Дневной лимит «AI-чат» исчерпан, доступен резерв путешественника"; assert.match(quotaSummary(q,false),/сейчас недоступен/);assert.match(quotaWarning(q,w,false),/сейчас не активен/);assert.match(quotaWarning({...q,reserveRemaining:0},w,true),/исчерпан$/);assert.match(quotaSummary(q,true),/доступен резерв/);assert.match(quotaSummary(quota("PLACE_SEARCH",{limitDay:0,remainingDay:0,summary:"Без суточного лимита"}),false),/лимит: 0/);
});
