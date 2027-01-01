import {UserRound,Briefcase,Heart,Brain,ChartNoAxesColumn, Bell} from "lucide-react";
import {accountNavigation,type AccountSection} from "./account-navigation-model.ts";
import "./account-navigation.css";

const icons={profile:UserRound,trips:Briefcase,favorites:Heart,preferences:Brain,limits:ChartNoAxesColumn,notifications:Bell};
export default function AccountNavigation({current,disabled=false}:{current:AccountSection;disabled?:boolean}){
 return <nav className="account-navigation" aria-label="Разделы личного кабинета">
  <div className="account-navigation-heading"><span>ЛИЧНЫЙ КАБИНЕТ</span><strong>Твоё пространство путешественника</strong></div>
  <ul>{accountNavigation(current).map(section=>{
    const Icon=icons[section.id];
    const content=<><Icon size={20} aria-hidden="true"/><span>{section.label}</span>{!section.ready&&<small>Скоро</small>}</>;
    return <li key={section.id}>{section.link&&!disabled?<a href={section.link} aria-current={section.active?"page":undefined}>{content}</a>:<span className="account-section-disabled" aria-disabled="true" aria-current={section.active?"page":undefined}>{content}</span>}</li>;
  })}</ul>
 </nav>;
}
