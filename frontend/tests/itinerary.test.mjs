import test from 'node:test';
import assert from 'node:assert/strict';
import {itineraryFrom,pointFrom,jobFrom,mapModel,fit,duration,rub,canEdit,protectedVisit,hasProtected,generationBody,partialBody,isActive} from '../src/itinerary-model.ts';
const price={quality:'UNKNOWN',unit:'PER_PERSON',childRate:null,source:null,reference:null,checkedOn:null,currency:'RUB',ageRates:[]};
const point=(patch={})=>({id:1,dayId:1,type:'ATTRACTION',name:'Учебная точка',description:null,address:null,latitude:59.93,longitude:30.3,startTime:'10:00',endTime:'12:00',durationMinutes:120,transportFromPrevious:null,costEstimate:null,orderIndex:1,source:'SERVER',version:0,dgisId:null,catalogVerifiedAt:null,requiredPlace:false,visited:false,openingHoursChecked:false,openingHoursVerifiedAt:null,openingHoursStatus:'OPENING_HOURS_UNKNOWN',pinned:false,manualTransport:false,exposure:'UNKNOWN',visitPrice:price,visitBooked:false,transportBooked:false,fixedTime:false,...patch});
const day=(patch={})=>({id:1,tripId:1,dayNumber:1,date:'2027-06-12',title:'День',summary:null,points:[point()],restDay:false,version:0,weather:null,...patch});
const route=(days)=>itineraryFrom({tripId:1,tripStatus:'READY',days,warnings:['Учебное предупреждение']},1);
const trip={id:1,myRole:'OWNER',status:'READY',version:4,pace:'MODERATE'};
const individual={maxPointsPerDay:6,bufferMinutes:10,maxTransferMinutes:45};
const leg={mode:'WALK',minutes:15,cost:null,note:null,price};
test('real itinerary preserves days, empty and rest, warning, unknown price, exact ordering',()=>{
 const r=route([day(),day({id:2,dayNumber:2,points:[],restDay:true}),day({id:3,dayNumber:3,points:[]})]);assert.equal(r.days.length,3);assert.equal(r.days[1].restDay,true);assert.equal(r.days[2].points.length,0);assert.equal(r.days[0].points[0].costEstimate,null);assert.equal(r.warnings.length,1);assert.throws(()=>route([day({points:[point(),point()]})]));assert.throws(()=>route([day({points:[point({dayId:3})]})]));
});
test('coordinates only from server, no lines across missing or no transport or different days',()=>{
 const r=route([day({points:[point(),point({id:2,orderIndex:2,longitude:30.32,transportFromPrevious:leg}),point({id:3,orderIndex:3,latitude:null,longitude:null,transportFromPrevious:leg}),point({id:4,orderIndex:4,longitude:30.33,transportFromPrevious:leg}),point({id:5,orderIndex:5,longitude:30.34})]}),day({id:2,dayNumber:2,points:[point({id:6,dayId:2})]})]);const m=mapModel(r.days,'all');assert.equal(m.markers.length,5);assert.equal(m.missing.length,1);assert.equal(m.links.length,1);assert.equal(m.links[0].from.point.id,1);assert.equal(m.links[0].to.point.id,2);assert.equal(mapModel(r.days,2).markers.length,1);assert.equal(fit([]),null);assert.ok(fit(m.markers).project(m.markers[0].position).every(Number.isFinite));
});
test('unknown and confirmed zero distinct, group rate explicit, durations not invented',()=>{
 assert.equal(rub(null,price),'Цена неизвестна');assert.match(rub(0,{...price,quality:'CONFIRMED',unit:'PER_GROUP'}),/0 ₽ за группу/);assert.match(rub(120,{...price,quality:'APPROXIMATE'}),/за взрослого · оценка/);assert.equal(duration(null),'Время неизвестно');assert.equal(duration(150),'2 ч 30 мин');
});
test('owner only versioned full generation, protected points block full, partial excludes rest',()=>{
 const r=route([day(),day({id:2,dayNumber:2,points:[],restDay:true})]);assert.equal(canEdit(trip),true);assert.equal(canEdit({...trip,myRole:'PARTICIPANT'}),false);assert.equal(canEdit({...trip,status:'ARCHIVED'}),false);assert.equal(hasProtected(r.days),false);assert.deepEqual(generationBody(trip,r.days,'INDIVIDUAL',individual,true),{regenerate:true,expectedRouteVersion:4,preferences:{pace:'INDIVIDUAL',paceSettings:individual},useTravelerProfile:true});assert.deepEqual(partialBody(trip,r.days,[1],false),{expectedRouteVersion:4,dayIds:[1],useTravelerProfile:false});assert.throws(()=>partialBody(trip,r.days,[2],false));assert.throws(()=>generationBody({...trip,myRole:'PARTICIPANT'},[],'SLOW',individual,false));assert.throws(()=>generationBody(trip,route([day({points:[point({source:'USER'})]})]).days,'SLOW',individual,false));for(const flag of ['requiredPlace','pinned','visited','visitBooked','transportBooked','fixedTime','manualTransport'])assert.equal(protectedVisit(pointFrom(point({[flag]:true}),1)),true);
});
test('job statuses and ownership id match; no false progress',()=>{
 const j={jobId:3,tripId:1,status:'PENDING',jobType:'FULL',selectionMode:'AI',plannerProfileVersion:1,warnings:[]};assert.equal(isActive(jobFrom(j,1)),true);assert.equal(isActive(jobFrom({...j,status:'PARTIAL',warnings:['Данные неполные']},1)),false);assert.throws(()=>jobFrom({...j,tripId:2},1));assert.throws(()=>jobFrom({...j,status:'DONE'},1));
});
