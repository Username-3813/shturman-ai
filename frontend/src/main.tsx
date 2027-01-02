import {lazy,Suspense,useEffect,useState,type ComponentType} from "react";
import {createRoot} from "react-dom/client";
import Home from "./home-page";
import {safeReturnPath} from "./login-model.ts";
import "@fontsource-variable/manrope";
import "./style.css";
import {Brand,CityScene,VisualCityProvider,cityId,cities} from "./city-scene";

// Only approved modules are tracked at each checkpoint. Local draft modules still
// resolve in the worktree without making an unapproved screen part of UI-01.
type CommonProps={night:boolean;onTheme:()=>void;onHome:()=>void};
type DemoProps=CommonProps&{initial:string|null};
type AccountProps=CommonProps&{path:string;initialMessage:string;initialCity:string|null;clearMessage:()=>void;returnPath?:string|null};
const demoLoader=import.meta.glob<{default:ComponentType<DemoProps>}>("./*workspace.tsx")["./demo-workspace.tsx"];
const accountLoader=import.meta.glob<{default:ComponentType<AccountProps>}>("./account*.tsx")["./account.tsx"];
const DemoWorkspace=demoLoader?lazy(demoLoader):null;
const AccountArea=accountLoader?lazy(accountLoader):null;
const routeCatalogLoader=import.meta.glob<{default:ComponentType<CommonProps>}>("./public-route-*.tsx")["./public-route-catalog.tsx"];
const PublicRouteCatalog=routeCatalogLoader?lazy(routeCatalogLoader):null;
const detailLoader=import.meta.glob<{default:ComponentType<CommonProps&{id:string}>}>("./public-route-*.tsx")["./public-route-detail.tsx"];
const PublicRouteDetail=detailLoader?lazy(detailLoader):null;
const favoritesLoader=import.meta.glob<{default:ComponentType<CommonProps>}>("./favorite-routes.tsx")["./favorite-routes.tsx"];
const FavoriteRoutes=favoritesLoader?lazy(favoritesLoader):null;
const loginLoader=import.meta.glob<{default:ComponentType<CommonProps&{returnPath?:string|null}>}>("./login-page.tsx")["./login-page.tsx"];
const LoginPage=loginLoader?lazy(loginLoader):null;
const registrationLoader=import.meta.glob<{default:ComponentType<CommonProps&{returnPath?:string|null;verifyOnly?:boolean}>}>("./registration-page.tsx")["./registration-page.tsx"];
const RegistrationPage=registrationLoader?lazy(registrationLoader):null;
const recoveryLoader=import.meta.glob<{default:ComponentType<CommonProps&{returnPath?:string|null;confirmMode:boolean}>}>("./password-recovery-page.tsx")["./password-recovery-page.tsx"];
const PasswordRecoveryPage=recoveryLoader?lazy(recoveryLoader):null;
const profileLoader=import.meta.glob<{default:ComponentType<CommonProps>}>("./profile-page.tsx")["./profile-page.tsx"];
const ProfilePage=profileLoader?lazy(profileLoader):null;
const travelerLoader=import.meta.glob<{default:ComponentType<CommonProps>}>("./traveler-profile-page.tsx")["./traveler-profile-page.tsx"];
const TravelerProfilePage=travelerLoader?lazy(travelerLoader):null;
const limitsLoader=import.meta.glob<{default:ComponentType<CommonProps>}>("./limits-page.tsx")["./limits-page.tsx"];
const LimitsPage=limitsLoader?lazy(limitsLoader):null;
const tripsLoader=import.meta.glob<{default:ComponentType<CommonProps&{detailId?:string|null}>}>("./trips-page.tsx")["./trips-page.tsx"];
const TripsPage=tripsLoader?lazy(tripsLoader):null;
const itineraryLoader=import.meta.glob<{default:ComponentType<CommonProps&{id:string}>}>("./itinerary-page.tsx")["./itinerary-page.tsx"];
const ItineraryPage=itineraryLoader?lazy(itineraryLoader):null;
type PreparationProps=CommonProps&{id?:string;initialMessage:string;initialCity:string|null;clearMessage:()=>void};
const preparationLoader=import.meta.glob<{default:ComponentType<PreparationProps>}>("./preparation-page.tsx")["./preparation-page.tsx"];
const PreparationPage=preparationLoader?lazy(preparationLoader):null;

function PendingRoute({night,loading=false}:{night:boolean;loading?:boolean}){
 return <main className={"home "+(night?"night":"")}><header className="home-header"><a className="logo" href="/#/" aria-label="Штурман AI, главная"><Brand/></a></header><CityScene className="home-hero"><h1 style={{fontSize:"clamp(28px,4vw,48px)"}}>{loading?"Открываем экран…":"Экран ещё не утверждён"}</h1>{!loading&&<><p>Этот раздел появится после отдельного согласования интерфейса.</p><a className="demo" href="/#/">Вернуться на главную</a></>}</CityScene></main>;
}

function route(){const [hashPath,query=""]=location.hash.split("?",2);const publicCatalog=hashPath==="#/routes";const favorites=hashPath==="#/favorites";const publicDetail=hashPath.match(/^#\/routes\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i)?.[1]||null;const pending=location.pathname!=="/"&&location.pathname!=="/index.html";const match=hashPath.match(/^#\/demo(?:\/([a-z]+))?$/);const account=hashPath.match(/^#(\/(?:login|register|verify-email|password-recovery|reset-password|profile|preferences|limits|trips(?:\/\d+(?:\/overview)?)?|prepare(?:\/[0-9a-f-]{36})?))$/i);const requested=new URLSearchParams(query).get("returnTo");const returnPath=safeReturnPath(requested);return match?{demo:true,id:match[1]||null,account:null,pending,publicCatalog,publicDetail,returnPath,favorites}:{demo:false,id:null,account:account?.[1]||null,pending,publicCatalog,publicDetail,returnPath,favorites};}
function seededCity(){const id=cityId(new URLSearchParams(location.search).get('city'));return cities.find(c=>c.id===id)?.name||null;}
function App(){
  const [initialMessage,setInitialMessage]=useState("");const [visualCity,setVisualCity]=useState<string|null>(seededCity);const [planCity,setPlanCity]=useState<string|null>(seededCity);
  const [page,setPage]=useState(route),[theme,setTheme]=useState<string|null>(()=>{try{return localStorage.getItem("shturman-ui-theme");}catch{return null;}});
  useEffect(()=>{const change=()=>{const r=route();setPage(r);if(r.demo||!r.account){setInitialMessage("");setPlanCity(null);}if(location.hash.startsWith("#/"))window.scrollTo(0,0);};window.addEventListener("hashchange",change);return()=>window.removeEventListener("hashchange",change);},[]);
  const night=theme?theme==="dark":page.demo||/^\/trips\/\d+$/.test(page.account||"");
  const toggle=()=>{const t=night?"light":"dark";setTheme(t);try{localStorage.setItem("shturman-ui-theme",t);}catch{}};
  return <VisualCityProvider value={{city:visualCity,choose:setVisualCity}}><Suspense fallback={<PendingRoute night={night} loading/>}>{page.pending?<PendingRoute night={night}/>:page.favorites?(FavoriteRoutes?<FavoriteRoutes night={night} onTheme={toggle} onHome={()=>{location.hash="#/";}}/>:<PendingRoute night={night}/>):page.publicDetail?(PublicRouteDetail?<PublicRouteDetail key={page.publicDetail} id={page.publicDetail} night={night} onTheme={toggle} onHome={()=>{location.hash="#/";}}/>:<PendingRoute night={night}/>):page.publicCatalog?(PublicRouteCatalog?<PublicRouteCatalog night={night} onTheme={toggle} onHome={()=>{location.hash="#/";}}/>:<PendingRoute night={night}/>):page.demo?(DemoWorkspace?<DemoWorkspace key={page.id||"catalog"} initial={page.id} onHome={()=>{location.hash="#/";}} night={night} onTheme={toggle}/>:<PendingRoute night={night}/>):page.account==="/login"?(LoginPage?<LoginPage key={page.returnPath||"login"} night={night} onTheme={toggle} returnPath={page.returnPath} onHome={()=>{location.hash="#/";}}/>:<PendingRoute night={night}/>):(page.account==="/register"||page.account==="/verify-email")?(RegistrationPage?<RegistrationPage key={page.account} night={night} onTheme={toggle} returnPath={page.returnPath} verifyOnly={page.account==="/verify-email"} onHome={()=>{location.hash="#/";}}/>:<PendingRoute night={night}/>):(page.account==="/password-recovery"||page.account==="/reset-password")?(PasswordRecoveryPage?<PasswordRecoveryPage key={page.account} night={night} onTheme={toggle} returnPath={page.returnPath} confirmMode={page.account==="/reset-password"} onHome={()=>{location.hash="#/";}}/>:<PendingRoute night={night}/>):page.account==="/preferences"?(TravelerProfilePage?<TravelerProfilePage night={night} onTheme={toggle} onHome={()=>{location.hash="#/";}}/>:<PendingRoute night={night}/>):page.account==="/limits"?(LimitsPage?<LimitsPage night={night} onTheme={toggle} onHome={()=>{location.hash="#/";}}/>:<PendingRoute night={night}/>):page.account?.match(/^\/trips\/[1-9]\d{0,18}$/)?(ItineraryPage?<ItineraryPage key={page.account} id={page.account.split("/")[2]} night={night} onTheme={toggle} onHome={()=>{location.hash="#/";}}/>:<PendingRoute night={night}/>):page.account?.match(/^\/trips(?:\/[1-9]\d{0,18}\/overview)?$/)?(TripsPage?<TripsPage key={page.account} detailId={page.account.split("/")[2]||null} night={night} onTheme={toggle} onHome={()=>{location.hash="#/";}}/>:<PendingRoute night={night}/>):page.account?.match(/^\/prepare(?:\/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})?$/i)?(PreparationPage?<PreparationPage key={page.account} id={page.account.split("/")[2]} night={night} onTheme={toggle} onHome={()=>{location.hash="#/";}} initialMessage={initialMessage} initialCity={planCity} clearMessage={()=>{setInitialMessage("");setPlanCity(null);}}/>:<PendingRoute night={night}/>):page.account==="/profile"?(ProfilePage?<ProfilePage night={night} onTheme={toggle} onHome={()=>{location.hash="#/";}}/>:<PendingRoute night={night}/>):page.account?(AccountArea?<AccountArea path={page.account} night={night} onTheme={toggle} initialMessage={initialMessage} initialCity={planCity} returnPath={page.returnPath} clearMessage={()=>{setInitialMessage("");setPlanCity(null);}} onHome={()=>{location.hash="#/";}}/>:<PendingRoute night={night}/>):<Home night={night} onTheme={toggle} city={visualCity} chooseCity={setVisualCity} onPlan={(text,selectedCity)=>{setInitialMessage(text);setPlanCity(selectedCity||visualCity);if(selectedCity)setVisualCity(selectedCity);location.hash="#/prepare";}}/>}</Suspense></VisualCityProvider>;
}
createRoot(document.getElementById("root")!).render(<App/>);
