export const HOME_PROMPT_LIMIT=2000;
export type HomeParams={days:string;people:string;budget:string};
export function composeHomePrompt(query:string,settings:boolean,params:HomeParams){
 const clean=query.trim();if(!clean)throw Error("Расскажи о своих планах или выбери самостоятельное заполнение.");
 const extras=settings?[["Длительность, дней",params.days],["Участников",params.people],["Бюджет, ₽",params.budget]].filter(([,v])=>v.trim()).map(([label,v])=>label+": "+v.trim()):[];
 const prompt=[clean,...extras].join(". ");
 if(prompt.length>HOME_PROMPT_LIMIT)throw Error("Описание вместе с параметрами не должно превышать 2000 символов. Сократи текст или заполни параметры на следующем экране.");
 return prompt;
}
