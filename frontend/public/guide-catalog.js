(()=>{
 const root=document.documentElement,theme=document.querySelector('.theme-button'),menu=document.querySelector('.catalog-menu'),nav=document.querySelector('#catalog-navigation');
 const readTheme=()=>{try{return localStorage.getItem('shturman-ui-theme')==='dark'?'dark':'light'}catch{return 'light'}};
 const setTheme=(value,save=false)=>{root.dataset.theme=value;theme.textContent=value==='dark'?'☀':'☾';theme.setAttribute('aria-label','Сменить тему');if(save)try{localStorage.setItem('shturman-ui-theme',value)}catch{}};
 setTheme(readTheme());theme.hidden=false;theme.addEventListener('click',()=>setTheme(root.dataset.theme==='dark'?'light':'dark',true));
 menu.hidden=false;
 const close=()=>{nav.classList.remove('open');menu.setAttribute('aria-expanded','false');menu.setAttribute('aria-label','Открыть меню');menu.textContent='☰'};
 menu.addEventListener('click',()=>{if(nav.classList.contains('open'))close();else{nav.classList.add('open');menu.setAttribute('aria-expanded','true');menu.setAttribute('aria-label','Закрыть меню');menu.textContent='×'}});
 nav.addEventListener('click',close);document.addEventListener('keydown',e=>{if(e.key==='Escape')close()});
 const search=document.querySelector('#guide-search'),clear=document.querySelector('[data-clear-search]'),filters=[...document.querySelectorAll('[data-filter]')],cards=[...document.querySelectorAll('[data-guide-card]')],count=document.querySelector('[data-result]'),empty=document.querySelector('.catalog-empty');
 if(search){
 document.querySelector('.catalog-search').hidden=false;document.querySelector('.catalog-filters').hidden=false;
 let filter='Все';const normalize=v=>v.toLocaleLowerCase('ru-RU').replaceAll('ё','е').trim();
 const sync=()=>{let n=0;const q=normalize(search.value);for(const card of cards){const matches=(!q||normalize(card.dataset.terms).includes(q))&&(filter==='Все'||card.dataset.tags.split('|').includes(filter));card.hidden=!matches;if(matches)n++}count.textContent=n+' из '+cards.length+' городов';empty.hidden=n!==0;clear.hidden=!q;for(const b of filters)b.setAttribute('aria-pressed',String(b.dataset.filter===filter))};
 search.addEventListener('input',sync);clear.addEventListener('click',()=>{search.value='';sync();search.focus()});for(const b of filters)b.addEventListener('click',()=>{filter=b.dataset.filter;sync()});document.querySelector('[data-reset]').addEventListener('click',()=>{search.value='';filter='Все';sync();search.focus()});
 }
 const gallery=document.querySelector('.catalog-backdrop'),controls=document.querySelector('.art-buttons'),label=document.querySelector('[data-art-label]'),slideCount=document.querySelector('[data-art-count]');
 const frames=JSON.parse(gallery.dataset.gallery);if(frames.length<2)return;const reduced=matchMedia('(prefers-reduced-motion: reduce)');let paused=reduced.matches,index=0,busy=false,timer;
 const pause=controls.querySelector('[data-pause]');const update=()=>{pause.textContent=paused?'▶':'Ⅱ';pause.setAttribute('aria-label',paused?'Возобновить смену картин':'Остановить смену картин')};
 const schedule=()=>{clearTimeout(timer);if(!paused&&!document.hidden)timer=setTimeout(()=>move(1),8500)};
 function move(delta){if(busy)return;busy=true;clearTimeout(timer);const next=(index+delta+frames.length)%frames.length,frame=frames[next],old=gallery.querySelector('.catalog-frame');const pic=document.createElement('picture');pic.className='catalog-next';const source=document.createElement('source');source.media='(max-width:700px)';source.srcset=frame.small;const img=document.createElement('img');img.alt='';pic.append(source,img);img.onload=()=>{index=next;label.textContent=frame.name+' · '+frame.description;slideCount.textContent=(index+1)+'/'+frames.length;pic.classList.add('visible');setTimeout(()=>{old.remove();pic.className='catalog-frame';busy=false;schedule()},reduced.matches?0:900)};img.onerror=()=>{pic.remove();busy=false;schedule()};gallery.insertBefore(pic,gallery.querySelector('.catalog-shade'));img.src=frame.src}
 controls.hidden=false;controls.querySelectorAll('[data-step]').forEach(btn=>btn.addEventListener('click',()=>move(Number(btn.dataset.step))));pause.addEventListener('click',()=>{paused=!paused;update();schedule()});document.addEventListener('visibilitychange',schedule);reduced.addEventListener('change',()=>{if(reduced.matches)paused=true;update();schedule()});update();schedule()
})();
