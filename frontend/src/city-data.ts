import art from "./city-art.json" with {type:"json"};
export const cities=[{"id":"spb","name":"Санкт-Петербург"},{"id":"kazan","name":"Казань"},{"id":"sochi","name":"Сочи"},{"id":"samara","name":"Самара"},{"id":"moscow","name":"Москва"},{"id":"nizhny","name":"Нижний Новгород"},{"id":"kaliningrad","name":"Калининград"},{"id":"ekaterinburg","name":"Екатеринбург"},{"id":"vladivostok","name":"Владивосток"},{"id":"yaroslavl","name":"Ярославль"}] as const;
export const guideCities=cities.slice(0,5);
export type CityId=typeof cities[number]["id"];
export function cityId(value:string|null|undefined):CityId|undefined{
 const name=value?.trim().toLocaleLowerCase("ru-RU").replaceAll("ё","е");
 return cities.find(c=>c.id===name||c.name.toLocaleLowerCase("ru-RU").replaceAll("ё","е")===name)?.id;
}
export function sceneArt(value:string|null|undefined){
 if(!value){const groups=cities.map(c=>art.filter(p=>p.city===c.id));return Array.from({length:Math.max(0,...groups.map(g=>g.length))},(_,n)=>groups.flatMap(g=>g.slice(n,n+1))).flat();}
 const id=cityId(value);
 return id?art.filter(p=>p.city===id):[];
}
export function cityCover(value:string|null|undefined){return sceneArt(value)[0]?.small||"/brand.svg";}
