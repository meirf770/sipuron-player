(function(){
  // Let the site's own player reach the end of this story, muted, so the site marks it as heard.
  var tok=window.__token, tries=0, clicked=false, m=null, sent=false;
  function finish(ok){ if(sent) return; sent=true; try{ Probe.onMarked(tok, ok); }catch(e){} }
  function go(){
    var ms=document.querySelectorAll('audio,video'); m=ms.length?ms[0]:null;
    if(!m && !clicked && tries>=3){
      var b=document.querySelector('button[aria-label="הפעלת השיעור"]');
      if(b){ b.click(); clicked=true; }
    }
    if(m){
      m.muted=true;
      var run=function(){
        if(!isFinite(m.duration)||m.duration<=0){ setTimeout(run,300); return; }
        m.addEventListener('ended',function(){
          window.__stopAll=true;
          document.querySelectorAll('audio,video').forEach(function(x){ try{ x.muted=true; x.pause(); }catch(e){} });
          setTimeout(function(){ finish(true); },1500);
        });
        try{ m.currentTime=Math.max(0,m.duration-1.5); }catch(e){}
        var p=m.play(); if(p&&p.catch) p.catch(function(e){ try{ Probe.onMarkNote(tok,'play refused: '+e.name); }catch(x){} });
      };
      run(); return;
    }
    if(++tries<50) setTimeout(go,400); else { try{ Probe.onMarkNote(tok,'no player'); }catch(x){} finish(false); }
  }
  try{ Probe.allowPlay(tok); }catch(e){}
  setTimeout(go,300);
  setTimeout(function(){ finish(false); },40000);
})();
