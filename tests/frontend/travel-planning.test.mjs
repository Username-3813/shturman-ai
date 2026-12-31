import test from 'node:test';
import assert from 'node:assert/strict';
import {coordinates,mapRoute,projection} from '../../src/main/resources/static/js/views/map-model.js';
import {logisticsBody,dailyBody,bookingBody,weatherConfirmable} from '../../src/main/resources/static/js/views/travel-planning.js';

test('coordinates preserve zero, reject null blank invalid and out-of-range values',()=>{
    assert.deepEqual(coordinates({latitude:0,longitude:0}),[0,0]);
    assert.deepEqual(coordinates({latitude:'55.75',longitude:'37.62'}),[37.62,55.75]);
    for(const p of [{latitude:null,longitude:1},{latitude:'',longitude:2},{latitude:91,longitude:1},{latitude:1,longitude:181},{latitude:'NaN',longitude:0}])assert.equal(coordinates(p),null);
});
test('map never connects across missing coordinates, missing transport or day boundary',()=>{
    const p=(n,transportFromPrevious=null)=>({id:n,orderIndex:n,latitude:55+n/100,longitude:37+n/100,transportFromPrevious});
    const days=[{dayNumber:1,points:[p(1),{id:2,latitude:null,longitude:null},p(3,{mode:'WALK'}),p(4,{mode:'BUS',cost:null}),p(5)]},{dayNumber:2,points:[p(6,{mode:'CAR'})]}];
    const m=mapRoute(days);
    assert.deepEqual(m.markers.map(x=>x.point.id),[1,3,4,5,6]);
    assert.equal(m.missing.length,1);assert.equal(m.legs.length,1);
    assert.deepEqual(m.legs.map(l=>[l.from.point.id,l.to.point.id,l.cost]),[[3,4,null]]);
    assert.equal(mapRoute(days,'2').markers.length,1);
    assert.equal(mapRoute(days,'2').legs.length,0);
});
test('single point projected to center and all positions remain visible',()=>{
    const m=mapRoute([{dayNumber:1,points:[{latitude:55,longitude:37}]}]);
    assert.deepEqual(projection(m.markers).project([37,55]),[320,160]);
    const pr=projection([{pos:[0,0]},{pos:[3,5]}]);for(const p of [[0,0],[3,5]]){const [x,y]=pr.project(p);assert.ok(x>=36&&x<=604&&y>=36&&y<=284);}
    assert.equal(projection([]),null);
});
const trip={startDate:'2027-01-01',endDate:'2027-01-04'};
const stay=(a,b)=>({nightFrom:a,nightUntil:b,latitude:'55.75',longitude:'37.62',label:'',startNextMorning:true,returnInEvening:true});
test('unknown origin is explicit, legacy estimate requires explicit choice',()=>{
    assert.deepEqual(logisticsBody(2,trip,'','',{}, {},[]),{expectedRouteVersion:2,arrivalTime:null,departureTime:null,logistics:{arrival:null,departure:null,stays:[]}});
    assert.equal(logisticsBody(2,trip,'','',{}, {},[],true).logistics,null);
});
test('logistics preserves coordinates, times and overnight date interval; rejects overlaps',()=>{
    const endpoint={enabled:true,latitude:'0',longitude:'0',reserveMinutes:'0',label:'Вокзал'};
    const body=logisticsBody(3,trip,'09:00','18:00',endpoint,{},[stay('2027-01-01','2027-01-02')]);
    assert.equal(body.logistics.arrival.position.latitude,0);assert.equal(body.logistics.arrival.reserveMinutes,0);
    assert.throws(()=>logisticsBody(3,trip,'','18:00',endpoint,{},[]));
    assert.throws(()=>logisticsBody(3,trip,'09:00','18:00',endpoint,{},[stay('2027-01-01','2027-01-03'),stay('2027-01-02','2027-01-04')]));
    assert.throws(()=>logisticsBody(3,trip,'09:00','18:00',endpoint,{},[],true));
    assert.throws(()=>logisticsBody(3,{startDate:'2027-01-01',endDate:'2027-01-01'},'18:00','10:00',{}, {},[]));
});
const meal=(kind,start,end,mode='BREAK')=>({kind,mode,windowStart:start,windowEnd:end,durationMinutes:'30',averagePerPerson:'0',preferences:''});
test('family ages preserve zero and unknown, meal amounts preserve explicit zero',()=>{
    const b=dailyBody(2,2,['0',''],[meal('BREAKFAST','08:00','09:00'),meal('DINNER','17:00','19:00','VENUE')]);
    assert.deepEqual(b.settings.children,[{age:0},{age:null}]);assert.equal(b.settings.meals[0].averagePerPerson,0);
    assert.equal(dailyBody(2,2,[],[],true).settings,null);
    assert.throws(()=>dailyBody(2,2,['18',''],[]));
    assert.throws(()=>dailyBody(2,2,['0'],[]));
});
test('meal windows cannot overlap, except skipped meals; confirmed duration real',()=>{
    assert.throws(()=>dailyBody(2,0,[],[meal('BREAKFAST','08:00','10:00'),meal('LUNCH','09:00','11:00')]));
    assert.equal(dailyBody(2,0,[],[meal('BREAKFAST','08:00','10:00','SKIP'),meal('LUNCH','09:00','11:00')]).settings.meals.length,2);
    assert.throws(()=>dailyBody(2,0,[],[meal('BREAKFAST','08:00','08:15')]));
});
test('booking is private record, group quantity bounded and release explicit',()=>{
    const b={kind:'TICKET',status:'PURCHASED',quantity:2,provider:'Test',reference:'ABC',note:''};
    assert.deepEqual(bookingBody(5,2,b).booking,{kind:'TICKET',status:'PURCHASED',quantity:2,provider:'Test',reference:'ABC',note:null});
    assert.throws(()=>bookingBody(5,1,b));assert.throws(()=>bookingBody(5,2,null,false,b));
    assert.throws(()=>bookingBody(5,2,{...b,status:'RESERVED'},false,b));
    assert.deepEqual(bookingBody(5,2,null,true,b),{expectedRouteVersion:5,booking:null,confirmRelease:true});
});
test('weather confirmation only exact fresh version with safe alternatives and available forecast',()=>{
    const p={previewId:'fixture',routeVersion:3,forecastAvailable:true,alternatives:[{pointId:1}],expiresAt:'2027-01-01T10:00:00Z'};
    const now=Date.parse('2027-01-01T09:00:00Z');
    assert.equal(weatherConfirmable(p,3,now),true);
    assert.equal(weatherConfirmable(p,4,now),false);assert.equal(weatherConfirmable({...p,forecastAvailable:false},3,now),false);
    assert.equal(weatherConfirmable({...p,alternatives:[]},3,now),false);
    assert.equal(weatherConfirmable(p,3,Date.parse(p.expiresAt)),false);
});
