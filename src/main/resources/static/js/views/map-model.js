export const MAP_COLORS=['#164e63','#0d9488','#1d4ed8','#a16207','#7c3aed','#be123c','#0369a1','#475569'];
export function coordinates(point){
    if(point?.latitude==null||point?.longitude==null||String(point.latitude).trim()===''||String(point.longitude).trim()==='')return null;
    const lat=Number(point.latitude),lng=Number(point.longitude);
    return Number.isFinite(lat)&&Number.isFinite(lng)&&Math.abs(lat)<=90&&Math.abs(lng)<=180?[lng,lat]:null;
}
export function mapRoute(days,selected='all'){
    const markers=[],legs=[],missing=[];
    for(const day of days||[]){
        if(selected!=='all'&&String(day.dayNumber)!==String(selected))continue;
        const points=Array.isArray(day.points)?day.points:[];
        const color=MAP_COLORS[(Math.max(1,Number(day.dayNumber)||1)-1)%MAP_COLORS.length];
        let previous=null;
        points.forEach((point,index)=>{
            const pos=coordinates(point),key=String(day.dayNumber)+'-'+(index+1);
            const marker={key,point,dayNumber:day.dayNumber,order:point.orderIndex??index+1,pos,color};
            if(pos)markers.push(marker);else missing.push(marker);
            // Never fabricate a link across missing coordinates, different days or unspecified transport.
            if(previous?.pos&&pos&&point.transportFromPrevious?.mode)legs.push({from:previous,to:marker,mode:point.transportFromPrevious.mode,cost:point.transportFromPrevious.cost,minutes:point.transportFromPrevious.minutes,color});
            previous=marker;
        });
    }
    return {markers,legs,missing};
}
export function projection(markers,width=640,height=320,padding=36){
    const points=markers.map(m=>m.pos);
    if(!points.length)return null;
    const minX=Math.min(...points.map(p=>p[0])),maxX=Math.max(...points.map(p=>p[0]));
    const minY=Math.min(...points.map(p=>p[1])),maxY=Math.max(...points.map(p=>p[1]));
    const middle=[(minX+maxX)/2,(minY+maxY)/2],lonFactor=Math.max(0.01,Math.cos(middle[1]*Math.PI/180));
    const dx=Math.max((maxX-minX)*lonFactor,0.0001),dy=Math.max(maxY-minY,0.0001);
    const scale=Math.min((width-2*padding)/dx,(height-2*padding)/dy);
    return {center:middle,span:Math.max(maxX-minX,maxY-minY),project:([x,y])=>[width/2+(x-middle[0])*lonFactor*scale,height/2-(y-middle[1])*scale]};
}
