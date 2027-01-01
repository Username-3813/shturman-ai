export const categories={HISTORY:"История",MUSEUMS:"Музеи",ARCHITECTURE:"Архитектура",NATURE:"Природа",PARKS:"Парки",ART:"Искусство",FAMILY:"Семья",FOOD:"Гастрономия",EVENTS:"События",SHOPPING:"Покупки",ACTIVE_RECREATION:"Активный отдых",WALKS:"Прогулки",SCIENCE:"Наука"} as const;
export const paces={SLOW:"Спокойный",MODERATE:"Умеренный",INTENSE:"Насыщенный",INDIVIDUAL:"Индивидуальный",NORMAL:"Обычный (прежний)",FAST:"Быстрый (прежний)"} as const;
export const seasons={WINTER:"Зима",SPRING:"Весна",SUMMER:"Лето",AUTUMN:"Осень"} as const;
export const groups={SOLO:"Один",COUPLE:"Вдвоём",FAMILY:"Семья",GROUP:"Компания"} as const;
export const sorts={NEWEST:"Новые",POPULAR:"Популярные",RATING:"По рейтингу",BUDGET_ASC:"По возрастанию бюджета"} as const;
export type Filters={q:string;city:string;minDays:string;maxDays:string;maxBudget:string;category:string;pace:string;season:string;groupKind:string;familySuitable:string;minRating:string;sort:string;size:string};
export const defaultFilters:Filters={q:"",city:"",minDays:"",maxDays:"",maxBudget:"",category:"",pace:"",season:"",groupKind:"",familySuitable:"",minRating:"",sort:"NEWEST",size:"6"};
export type Card={id:string;title:string;description:string;city:string;durationDays:number;attractionCount:number;estimatedBudgetPerPerson:number|null;budgetCompleteness:number|null;currency:string;pace:keyof typeof paces;season:keyof typeof seasons;groupKind:keyof typeof groups;familySuitable:boolean|null;categories:(keyof typeof categories)[];coverUrl:string|null;publishedAt:string;rating:number|null;ratingCount:number;favoriteCount:number;favorite:boolean;myRating:number|null};
export type Page={content:Card[];page:number;size:number;hasNext:boolean};
export const routeUuid=/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
export type CatalogErrorKind="disabled"|"request"|"rate"|"invalid";
export class CatalogError extends Error{kind:CatalogErrorKind;retryAfter?:number;constructor(kind:CatalogErrorKind,message:string,retryAfter?:number){super(message);this.name="CatalogError";this.kind=kind;this.retryAfter=retryAfter;}}
const own=(o:object,v:string)=>Object.prototype.hasOwnProperty.call(o,v);
const optionalInt=(raw:string,min:number,max:number,label:string)=>{const s=raw.trim();if(!s)return null;if(!/^\d+$/.test(s)||Number(s)<min||Number(s)>max)throw Error(label);return Number(s)};
const optionalDecimal=(raw:string,min:number,max:number,label:string)=>{const s=raw.trim().replace(",",".");if(!s)return null;if(!/^\d+(?:\.\d{1,2})?$/.test(s)||!Number.isFinite(Number(s))||Number(s)<min||Number(s)>max)throw Error(label);return s};
export function catalogQuery(f:Filters,page=0):URLSearchParams{
 const q=f.q.trim(),city=f.city.trim();if(q.length>120||city.length>255)throw Error("Поиск до 120 символов, город до 255.");
 const min=optionalInt(f.minDays,1,14,"Длительность от 1 до 14 дней.");
 const max=optionalInt(f.maxDays,1,14,"Длительность от 1 до 14 дней.");if(min!==null&&max!==null&&min>max)throw Error("Минимальная длительность не может превышать максимальную.");
 const budget=optionalDecimal(f.maxBudget,0,999999999999.99,"Бюджет: неотрицательная сумма с точностью до копеек.");
 const rating=optionalDecimal(f.minRating,1,5,"Рейтинг от 1 до 5.");
 for(const [value,allowed] of [[f.category,categories],[f.pace,paces],[f.season,seasons],[f.groupKind,groups],[f.sort,sorts]] as const)if(value&&!own(allowed,value))throw Error("Неизвестный параметр.");
 if(!own(sorts,f.sort)||!["","true","false"].includes(f.familySuitable))throw Error("Неизвестный параметр.");
 const size=optionalInt(f.size,1,50,"Размер страницы от 1 до 50.");if(size===null||!Number.isInteger(page)||page<0||page>1000)throw Error("Некорректная страница.");
 const p=new URLSearchParams({page:String(page),size:String(size),sort:f.sort});
 const params={q,city,minDays:min,maxDays:max,maxBudget:budget,category:f.category,pace:f.pace,season:f.season,groupKind:f.groupKind,familySuitable:f.familySuitable,minRating:rating};
 for(const [k,v] of Object.entries(params))if(v!==null&&v!=="")p.set(k,String(v));return p;
}
const isObject=(v:unknown):v is Record<string,unknown>=>!!v&&typeof v==="object"&&!Array.isArray(v);
const number=(v:unknown)=>typeof v==="number"&&Number.isFinite(v);
const int=(v:unknown,min:number,max:number)=>number(v)&&Number.isSafeInteger(v)&&Number(v)>=min&&Number(v)<=max;
const nonEmpty=(v:unknown,max:number)=>typeof v==="string"&&v.trim().length>0&&v.length<=max;
export function validatePage(data:unknown,expectedPage:number,expectedSize:number):Page{
 if(!isObject(data)||data.page!==expectedPage||data.size!==expectedSize||typeof data.hasNext!=="boolean"||!Array.isArray(data.content)||data.content.length>expectedSize)throw new CatalogError("invalid","Сервер вернул некорректную страницу каталога.");
 const ids=new Set<string>();const content=data.content.map((c:unknown)=>{
  if(!isObject(c)||typeof c.id!=="string"||!routeUuid.test(c.id)||ids.has(c.id)||!nonEmpty(c.title,120)||!nonEmpty(c.description,1000)||!nonEmpty(c.city,255)||!int(c.durationDays,1,14)||!int(c.attractionCount,1,Number.MAX_SAFE_INTEGER)||!nonEmpty(c.currency,8)||typeof c.pace!=="string"||!own(paces,c.pace)||typeof c.season!=="string"||!own(seasons,c.season)||typeof c.groupKind!=="string"||!own(groups,c.groupKind)||!Array.isArray(c.categories)||c.categories.some(k=>typeof k!=="string"||!own(categories,k))||!(c.familySuitable==null||typeof c.familySuitable==="boolean")||!(c.estimatedBudgetPerPerson==null||(number(c.estimatedBudgetPerPerson)&&Number(c.estimatedBudgetPerPerson)>=0))||!(c.budgetCompleteness==null||int(c.budgetCompleteness,0,100))||!(c.rating==null||(number(c.rating)&&Number(c.rating)>=1&&Number(c.rating)<=5))||!int(c.ratingCount,0,Number.MAX_SAFE_INTEGER)||!int(c.favoriteCount,0,Number.MAX_SAFE_INTEGER)||typeof c.favorite!=="boolean"||!(c.myRating==null||int(c.myRating,1,5))||typeof c.publishedAt!=="string"||!Number.isFinite(Date.parse(c.publishedAt)))throw new CatalogError("invalid","Сервер вернул некорректную карточку маршрута.");
  ids.add(c.id);return {...c,estimatedBudgetPerPerson:c.estimatedBudgetPerPerson??null,budgetCompleteness:c.budgetCompleteness??null,familySuitable:c.familySuitable??null,coverUrl:typeof c.coverUrl==="string"?c.coverUrl:null,rating:c.rating??null,myRating:c.myRating??null} as Card;
 });return {content,page:expectedPage,size:expectedSize,hasNext:data.hasNext};
}
export function budgetLabel(card:Pick<Card,"estimatedBudgetPerPerson"|"currency">){
 if(card.estimatedBudgetPerPerson==null)return "Бюджет не рассчитан";
 const value=card.estimatedBudgetPerPerson.toLocaleString("ru-RU",{maximumFractionDigits:2});return value+" "+(card.currency==="RUB"?"₽":card.currency)+" / чел.";
}
export async function fetchPublicRoutes(filters:Filters,page=0,signal?:AbortSignal):Promise<Page>{
 const q=catalogQuery(filters,page);let response:Response;
 try{response=await fetch("/api/v1/public-routes?"+q.toString(),{method:"GET",credentials:"omit",cache:"no-store",redirect:"error",signal,headers:{Accept:"application/json"}})}catch(e){if(signal?.aborted)throw e;throw new CatalogError("request","Не удалось подключиться к каталогу. Попробуй позже.");}
 let data:unknown;try{data=await response.json()}catch{data=null;}
 if(!response.ok){const message=isObject(data)&&typeof data.message==="string"?data.message:"";
  if(response.status===503&&/отключ[её]н/i.test(message))throw new CatalogError("disabled","Публичный каталог пока отключён.");
  if(response.status===429){const r=response.headers.get("Retry-After");throw new CatalogError("rate","Слишком много запросов. Повтори позже.",r&&/^\d+$/.test(r)?Number(r):undefined);}
  throw new CatalogError("request",response.status===400?"Сервер отклонил параметры поиска. Проверь фильтры.":"Не удалось получить маршруты. Попробуй позже.");
 }
 return validatePage(data,page,Number(q.get("size")));
}
