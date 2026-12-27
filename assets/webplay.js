(function(){
  var tok=window.__token, tries=0, m=null, clicked=false;
  function pick(){ if(window.__media) return window.__media; var ms=document.querySelectorAll('audio,video'); return ms.length?ms[0]:null; }
  function tick(){
    if(!m) return;
    try{ Probe.onTick(tok, Math.round(m.currentTime*1000), isFinite(m.duration)?Math.round(m.duration*1000):0, !m.paused, !!m.ended); }catch(e){}
  }
  window.__cmd=function(c){
    if(!m) m=pick();
    if(!m) return;
    if(c==='play'){ window.__allowAudible=true; window.__stopAll=false; m.muted=false; m.play(); }
    else if(c==='pause'){ m.pause(); }
    else if(c.indexOf('seek:')===0){ m.currentTime=Math.max(0,m.currentTime+parseInt(c.substring(5),10)/1000); }
    else if(c.indexOf('to:')===0){ m.currentTime=parseInt(c.substring(3),10)/1000; }
    else if(c.indexOf('speed:')===0){ m.playbackRate=parseFloat(c.substring(6)); }
    else if(c.indexOf('start:')===0){
      var p=c.split(':'); var pos=parseInt(p[1],10)||0; var sp=parseFloat(p[2])||1;
      window.__allowAudible=true; window.__stopAll=false; m.muted=false; m.playbackRate=sp;
      if(pos>3000 && (!isFinite(m.duration)||pos<m.duration*1000-15000)) m.currentTime=pos/1000;
      m.play();
    }
    tick();
  };
  function go(){
    m=pick();
    if(!m && !clicked && tries>=3){
      var b=document.querySelector('button[aria-label="הפעלת השיעור"]');
      if(b){ b.click(); clicked=true; }
    }
    if(m){ try{ m.pause(); }catch(e){} Probe.onWebReady(tok); setInterval(tick,1000); return; }
    if(++tries<50) setTimeout(go,400);
  }
  try{ Probe.allowPlay(tok); }catch(e){}
  setTimeout(go,300);
})();
