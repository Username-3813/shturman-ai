export const accountSections = [
  {id:"profile",label:"Профиль",href:"#/profile",ready:true},
  {id:"trips",label:"Мои поездки",href:"#/trips",ready:false},
  {id:"favorites",label:"Избранное",href:"#/favorites",ready:true},
  {id:"preferences",label:"Предпочтения и память ИИ",href:"#/preferences",ready:false},
  {id:"limits",label:"Мои лимиты",href:"#/limits",ready:false},
  {id:"notifications",label:"Уведомления",href:"#/notifications",ready:false},
] as const;
export type AccountSection = typeof accountSections[number]["id"];
export function accountNavigation(current:AccountSection) {
  return accountSections.map(section=>({...section,active:section.id===current,link:section.ready?section.href:null}));
}
