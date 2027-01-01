import {routeUuid} from "./public-routes-api.ts";
export const categories={HISTORY:"История",MUSEUMS:"Музеи",ARCHITECTURE:"Архитектура",NATURE:"Природа",PARKS:"Парки",ART:"Искусство",FAMILY:"Семейные развлечения",FOOD:"Местная кухня",EVENTS:"Мероприятия",SHOPPING:"Шопинг",ACTIVE_RECREATION:"Активный отдых",WALKS:"Прогулки",SCIENCE:"Наука и техника"} as const;
export const foodOptions={LOCAL_CUISINE:"Местная кухня",VEGETARIAN:"Вегетарианское",CAFES:"Кафе",QUICK_MEALS:"Быстрые перекусы",HOME_STYLE:"Домашняя кухня"} as const;
export const paces={SLOW:"Спокойный",MODERATE:"Умеренный",INTENSE:"Насыщенный"} as const;
export const transportOptions={WALK:"Пешком",PUBLIC_TRANSPORT:"Общественный транспорт",TAXI:"Такси",CARSHARING:"Каршеринг",COMBINED:"Комбинированный"} as const;
export const spendingOptions={ECONOMY:"Экономный",MODERATE:"Умеренный",COMFORT:"Комфортный"} as const;
export type Category=keyof typeof categories;
export type Food=keyof typeof foodOptions;
export type Preferences={favoriteCategories:Category[];dislikedCategories:Category[];pace:keyof typeof paces|null;transportPreference:keyof typeof transportOptions|null;maxDailyWalkingKm:number|null;maxContinuousWalkingMinutes:number|null;preferredDayStart:string|null;preferredDayEnd:string|null;foodPreferences:Food[];spendingLevel:keyof typeof spendingOptions|null;preferFreeEvents:boolean|null};
export type TravelerProfile={saved:boolean;revision:string|null;allowAi:boolean;consentVersion:string|null;consentedAt:string|null;aiConsentedAt:string|null;updatedAt:string|null;preferences:Preferences};
export const profilePath="/api/v1/users/me/traveler-profile";
export function emptyPreferences():Preferences{return {favoriteCategories:[],dislikedCategories:[],pace:null,transportPreference:null,maxDailyWalkingKm:null,maxContinuousWalkingMinutes:null,preferredDayStart:null,preferredDayEnd:null,foodPreferences:[],spendingLevel:null,preferFreeEvents:null};}
function object(v:unknown){if(!v||typeof v!=="object"||Array.isArray(v))throw Error("Некорректные данные предпочтений.");return v as Record<string,unknown>;}
function choice<T extends string>(v:unknown,options:Readonly<Record<T,string>>,label:string):T|null{if(v==null)return null;if(typeof v!=="string"||!Object.hasOwn(options,v))throw Error("Недопустимое значение: "+label);return v as T;}
function list<T extends string>(v:unknown,options:Readonly<Record<T,string>>,limit:number,label:string):T[]{if(v==null)return [];if(!Array.isArray(v)||v.length>limit||new Set(v).size!==v.length||v.some(x=>x==null))throw Error(label+": до "+limit+" разных значений.");return v.map(x=>choice(x,options,label)!);}
function range(v:unknown,min:number,max:number,label:string){if(v==null)return null;if(typeof v!=="number"||!Number.isInteger(v)||v<min||v>max)throw Error(label+": от "+min+" до "+max+".");return v;}
function time(v:unknown){if(v==null)return null;if(typeof v!=="string"||!/^([01]\d|2[0-3]):[0-5]\d(?::00(?:\.0+)?)?$/.test(v))throw Error("Время указывается с точностью до минуты.");return v.slice(0,5);}
export function preferencesFrom(value:unknown):Preferences{
 const p=object(value),favoriteCategories=list(p.favoriteCategories,categories,8,"Любимые категории"),dislikedCategories=list(p.dislikedCategories,categories,8,"Нежелательные категории"),preferredDayStart=time(p.preferredDayStart),preferredDayEnd=time(p.preferredDayEnd);
 if(favoriteCategories.some(c=>dislikedCategories.includes(c)))throw Error("Категория не может одновременно нравиться и не нравиться.");
 if(preferredDayStart&&preferredDayEnd&&preferredDayStart>=preferredDayEnd)throw Error("Начало дня должно быть раньше окончания.");
 if(p.preferFreeEvents!=null&&typeof p.preferFreeEvents!=="boolean")throw Error("Некорректный выбор бесплатных событий.");
 return {favoriteCategories,dislikedCategories,pace:choice(p.pace,paces,"темп"),transportPreference:choice(p.transportPreference,transportOptions,"транспорт"),maxDailyWalkingKm:range(p.maxDailyWalkingKm,1,50,"Пешком за день, км"),maxContinuousWalkingMinutes:range(p.maxContinuousWalkingMinutes,5,240,"Пешком без перерыва, мин"),preferredDayStart,preferredDayEnd,foodPreferences:list(p.foodPreferences,foodOptions,5,"Питание"),spendingLevel:choice(p.spendingLevel,spendingOptions,"расходы"),preferFreeEvents:p.preferFreeEvents==null?null:p.preferFreeEvents as boolean};
}
function stamp(v:unknown){if(typeof v!=="string"||!Number.isFinite(Date.parse(v)))throw Error("Некорректная дата согласия.");return v;}
export function travelerProfileFrom(value:unknown):TravelerProfile{
 const p=object(value);if(typeof p.saved!=="boolean"||typeof p.allowAi!=="boolean")throw Error("Некорректный статус памяти.");
 if(!p.saved){if(p.revision!=null||p.allowAi||p.preferences!=null||p.consentedAt!=null||p.aiConsentedAt!=null||p.updatedAt!=null||p.consentVersion!=null)throw Error("Некорректный пустой профиль.");return {saved:false,revision:null,allowAi:false,consentVersion:null,consentedAt:null,aiConsentedAt:null,updatedAt:null,preferences:emptyPreferences()};}
 if(typeof p.revision!=="string"||!routeUuid.test(p.revision)||typeof p.consentVersion!=="string"||!p.consentVersion||(!p.allowAi&&p.aiConsentedAt!=null))throw Error("Некорректная версия или согласие.");
 return {saved:true,revision:p.revision,allowAi:p.allowAi,consentVersion:p.consentVersion,consentedAt:stamp(p.consentedAt),aiConsentedAt:p.allowAi?stamp(p.aiConsentedAt):null,updatedAt:stamp(p.updatedAt),preferences:preferencesFrom(p.preferences)};
}
export function saveBody(expectedRevision:string|null,consentToStore:boolean,allowAi:boolean,preferences:Preferences){
 if(expectedRevision!==null&&!routeUuid.test(expectedRevision))throw Error("Обнови профиль перед сохранением.");
 if(consentToStore!==true||typeof allowAi!=="boolean")throw Error("Требуется явное согласие на хранение.");
 return {expectedRevision,consentToStore:true,allowAi,preferences:preferencesFrom(preferences)};
}
export function deletionPath(revision:string|null){if(!revision||!routeUuid.test(revision))throw Error("Обнови профиль перед удалением.");return profilePath+"?expectedRevision="+encodeURIComponent(revision);}
export function equalPreferences(a:Preferences,b:Preferences){return JSON.stringify(a)===JSON.stringify(b);}
export function refreshRequired(status:number|null){return status===409||status===0||status===null||status>=500;}
