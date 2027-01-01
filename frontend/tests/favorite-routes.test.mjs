import test from 'node:test';
import assert from 'node:assert/strict';
import {favoritePagePath,favoriteRemovePath,validateFavoritePage,previousIfEmpty,favoriteLoginPath} from '../src/favorite-routes-model.ts';
const id='12345678-1234-1234-1234-123456789abc';
const card={id,title:'Учебный маршрут',description:'Изолированный пример',city:'Казань',durationDays:3,attractionCount:5,estimatedBudgetPerPerson:null,budgetCompleteness:0,currency:'RUB',pace:'SLOW',season:'SUMMER',groupKind:'FAMILY',familySuitable:true,categories:['FAMILY'],coverUrl:null,publishedAt:'2027-01-01T10:00:00Z',rating:null,ratingCount:0,favoriteCount:1,favorite:true,myRating:null};
test('favorite route list has only authenticated Swagger page and size parameters',()=>{
 assert.equal(favoritePagePath(2,12),'/api/v1/users/me/favorite-routes?page=2&size=12');
 for(const [p,s] of [[-1,6],[1001,6],[1.5,6],[0,0],[0,51]])assert.throws(()=>favoritePagePath(p,s));
 assert.equal(favoriteRemovePath(id),'/api/v1/public-routes/'+id+'/favorite');
 assert.throws(()=>favoriteRemovePath('../other'));
 assert.equal(favoriteLoginPath,'#/login?returnTo=%2Ffavorites');
});
test('favorite page accepts only server-confirmed saved cards, rejects duplicates and wrong pagination',()=>{
 const page={content:[card],page:0,size:6,hasNext:false};
 assert.equal(validateFavoritePage(page,0,6).content[0].favorite,true);
 assert.throws(()=>validateFavoritePage({...page,content:[{...card,favorite:false}]},0,6));
 assert.throws(()=>validateFavoritePage({...page,content:[card,card]},0,6));
 assert.throws(()=>validateFavoritePage({...page,page:1},0,6));
});
test('empty last page backs up; true empty collection remains on page zero',()=>{
 assert.equal(previousIfEmpty({content:[],page:1,size:6,hasNext:false}),0);
 assert.equal(previousIfEmpty({content:[],page:0,size:6,hasNext:false}),0);
 assert.equal(previousIfEmpty({content:[card],page:2,size:6,hasNext:false}),2);
});
