import test from 'node:test';
import assert from 'node:assert/strict';
import {addPlaceBody,replacePlaceBody,flagsBody,scheduleBody,moveBody,restBody,dateRange,limitBody,priceBody,expenseBody,expenseDeleteQuery,canMove,canReplace} from '../../src/main/resources/static/js/views/manual-editing.js';

test('confirmed IDs only: add and replace carry exact route version and consent',()=>{
    assert.deepEqual(addPlaceBody(0,'abc:1','10:00','11:30',true,false),{expectedRouteVersion:0,externalId:'abc:1',startTime:'10:00',endTime:'11:30',allowUnverifiedHours:true,allowRevisit:false});
    assert.deepEqual(replacePlaceBody(5,'abc:2',true),{expectedRouteVersion:5,externalId:'abc:2',allowRevisit:true});
    assert.throws(()=>addPlaceBody(0,'unknown place','12:00','11:00'));
    assert.throws(()=>replacePlaceBody(undefined,'abc'));
});
test('flag edits are minimal and require catalog confirmation where appropriate',()=>{
    const p={dgisId:'abc',catalogVerifiedAt:'date',requiredPlace:true,pinned:false,visited:false};
    assert.deepEqual(flagsBody(1,p,{requiredPlace:true,pinned:true,visited:false}),{expectedRouteVersion:1,pinned:true});
    assert.throws(()=>flagsBody(1,{}, {visited:true}));
    assert.throws(()=>flagsBody(1,p,{requiredPlace:true}));
});
test('schedule contains only changed slots and preserves unchanged values',()=>{
    const day={points:[{id:1,startTime:'10:00',endTime:'11:00',fixedTime:false},{id:2,startTime:'12:00',endTime:'13:00',fixedTime:true}]};
    const body=scheduleBody(4,day,[{pointId:1,startTime:'10:30',endTime:'11:30',fixedTime:true},{pointId:2,startTime:'12:00',endTime:'13:00',fixedTime:true}],true);
    assert.deepEqual(body,{expectedRouteVersion:4,slots:[{pointId:1,startTime:'10:30',endTime:'11:30',fixedTime:true}],allowUnverifiedHours:true});
    assert.throws(()=>scheduleBody(4,{...day,restDay:true},[]));
    assert.throws(()=>scheduleBody(4,day,[{pointId:1,startTime:'12:00',endTime:'11:00'}]));
});
test('move sends full source and destination permutations without losing IDs',()=>{
    const days=[{id:1,points:[{id:11},{id:12,source:'EXTERNAL'}]},{id:2,points:[{id:21}]},{id:3,restDay:true,points:[]}];
    assert.deepEqual(moveBody(3,days,12,2,1,'10:00','11:00'),{expectedRouteVersion:3,days:[{dayId:1,points:[{pointId:11}]},{dayId:2,points:[{pointId:12,startTime:'10:00',endTime:'11:00'},{pointId:21}]}],allowUnverifiedHours:false});
    assert.throws(()=>moveBody(3,days,12,3,1,'10:00','11:00'));
    assert.throws(()=>moveBody(3,days,12,2,3,'10:00','11:00'));
    assert.equal(canMove({source:'EXTERNAL'}),true);
    assert.equal(canMove({visitBooked:true}),false);
    assert.equal(canReplace({transportFromPrevious:{cost:0}}),false);
});
test('calendar days inclusive without timezone shift, explicit rest clear',()=>{
    assert.deepEqual(dateRange('2027-01-31','2027-02-02'),['2027-01-31','2027-02-01','2027-02-02']);
    assert.deepEqual(restBody(2,['2027-02-01'],['2027-02-01'],true),{expectedRouteVersion:2,dates:['2027-02-01'],confirmClearDay:true});
    assert.throws(()=>restBody(2,['2027-02-03'],['2027-02-01'],false));
});
test('budget limit null versus zero and no rounding invented',()=>{
    assert.deepEqual(limitBody(2,''),{expectedRouteVersion:2,amount:null});
    assert.deepEqual(limitBody(2,'0'),{expectedRouteVersion:2,amount:0});
    assert.throws(()=>limitBody(2,'12.345'));
});
test('prices mark unknown, explicitly free, adult and group units',()=>{
    assert.equal(priceBody(4,'UNKNOWN','PER_GROUP','99','2','x','2027-01-01').amount,null);
    assert.equal(priceBody(4,'APPROXIMATE','PER_PERSON','0','','','').amount,0);
    assert.equal(priceBody(4,'APPROXIMATE','PER_PERSON','100','','','').childRate,null);
    assert.throws(()=>priceBody(4,'CONFIRMED','PER_PERSON','10','','',''));
    assert.throws(()=>priceBody(4,'APPROXIMATE','PER_GROUP','500','10','',''));
    const rates=[{minAge:0,maxAge:6,amount:0}];
    assert.deepEqual(priceBody(4,'APPROXIMATE','PER_PERSON','100','','','',rates).ageRates,rates);
});
test('expense body links valid article, does not invent day or child tariff',()=>{
    assert.deepEqual(expenseBody(3,{category:'TICKETS',amount:'400.01',note:' deposit ',routePointId:7,articleKind:'VISIT',settlesArticle:true,dayPlanId:2,expectedUpdatedAt:'2026-01-01T10:00:00Z'}),
        {expectedRouteVersion:3,category:'TICKETS',amount:400.01,note:'deposit',dayPlanId:2,routePointId:7,articleKind:'VISIT',settlesArticle:true,clearLink:false,expectedUpdatedAt:'2026-01-01T10:00:00Z'});
    assert.throws(()=>expenseBody(3,{category:'FOOD',amount:'0'}));
    assert.throws(()=>expenseBody(3,{category:'FOOD',amount:'3',settlesArticle:true}));
});
test('delete expense requires both tokens and percent-encodes timestamp',()=>{
    assert.equal(expenseDeleteQuery(0,'2026-01-01T00:00:00.123456Z'),'?expectedRouteVersion=0&expectedUpdatedAt=2026-01-01T00%3A00%3A00.123456Z');
    assert.throws(()=>expenseDeleteQuery(0,null));
});
