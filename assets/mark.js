(function(){
  // Let the site's own player reach the end of this story, silently, so the site marks it as heard.
  var tok=window.__token, tries=0, clicked=false, sent=false, started=false;
  function note(s){ try{ Probe.onMarkNote(tok,s); }catch(e){} }
  function finish(ok){ if(sent) return; sent=true; try{ Probe.onMarked(tok, ok); }catch(e){} }
  function media(){ return window.__media || document.querySelector('audio,video'); }
  function go(){
    var m=media();
    if(!m || !started){
      if(!clicked && tries>=3){
        var b=document.querySelector('button[aria-label="הפעלת השיעור"]');
        if(b){ b.click(); clicked=true; note('pressed play'); }
      }
      if(m && !m.paused) started=true;
      if(!started){ if(++tries<60){ setTimeout(go,400); return; } note('no player'); finish(false); return; }
    }
    // The site puts its own saved place back after starting, so keep moving to the end until it ends.
    if(window.__ended || m.ended){ note('ended'); setTimeout(function(){ finish(true); },2000); return; }
    if(isFinite(m.duration) && m.duration>0 && m.currentTime < m.duration-3){ try{ m.currentTime=m.duration-1.5; }catch(e){} }
    if(m.paused){ var p=m.play(); if(p&&p.catch) p.catch(function(e){ note('play refused: '+e.name); }); }
    if(++tries<150) setTimeout(go,400); else { note('did not end'); finish(false); }
  }
  setTimeout(go,300);
})();
