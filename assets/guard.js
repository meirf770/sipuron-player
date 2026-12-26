(function(){
  // Runs first on every hidden story page: keeps the site's player silent unless the app asks
  // for sound, stops it after the end, and reports when the site moves on to another story.
  if(window.__guard) return; window.__guard=1;
  document.addEventListener('play',function(e){
    var m=e.target;
    if(window.__stopAll){ try{ m.muted=true; m.pause(); }catch(x){} return; }
    if(!window.__allowAudible){ try{ m.muted=true; }catch(x){} }
  },true);
  document.addEventListener('ended',function(){ if(!window.__keepGoing) window.__stopAll=true; },true);
  function nav(){ try{ Probe.onNav(window.__token, location.href); }catch(e){} }
  ['pushState','replaceState'].forEach(function(k){
    var o=history[k]; if(!o) return;
    history[k]=function(){ var r=o.apply(this,arguments); nav(); return r; };
  });
  window.addEventListener('popstate',nav);
})();
