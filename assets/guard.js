(function(){
  // Runs first on every hidden story page. The site's player may keep its audio outside the page
  // (new Audio()), so catch every media element when it starts: keep it silent unless the app asks
  // for sound, stop it after the end, and report when the site moves on to another story.
  if(window.__guard) return; window.__guard=1;
  var P=HTMLMediaElement.prototype, op=P.play;
  var md=Object.getOwnPropertyDescriptor(P,'muted');
  try{
    Object.defineProperty(P,'muted',{configurable:true,enumerable:md.enumerable,
      get:function(){ return md.get.call(this); },
      set:function(v){ md.set.call(this, window.__allowAudible ? v : true); }});
  }catch(e){}
  function hook(m){
    window.__media=m;
    if(m.__hooked) return; m.__hooked=1;
    m.addEventListener('ended',function(){ window.__ended=true; if(!window.__keepGoing) window.__stopAll=true; });
  }
  P.play=function(){
    hook(this);
    if(window.__stopAll){ try{ this.pause(); }catch(e){} return Promise.resolve(); }
    if(!window.__allowAudible){ try{ md.set.call(this,true); }catch(e){} }
    return op.apply(this,arguments);
  };
  document.addEventListener('play',function(e){ hook(e.target); },true);
  function nav(){ try{ Probe.onNav(window.__token, location.href); }catch(e){} }
  ['pushState','replaceState'].forEach(function(k){
    var o=history[k]; if(!o) return;
    history[k]=function(){ var r=o.apply(this,arguments); nav(); return r; };
  });
  window.addEventListener('popstate',nav);
})();
