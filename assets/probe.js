(function(){
  var tok=window.__token, clicked=false, tries=0, done=false;
  function media(){ return Array.prototype.slice.call(document.querySelectorAll('audio,video')); }
  function find(){
    var wm=window.__media; if(wm){ var ws=wm.currentSrc||wm.src||''; if(ws && ws.indexOf('about:')!==0) return ws; }
    var ms=media();
    for(var i=0;i<ms.length;i++){
      var m=ms[i]; m.muted=true;
      var s=m.currentSrc||m.src||'';
      if(!s){ var so=m.querySelector('source[src]'); if(so) s=so.src; }
      if(s && s.indexOf('about:')!==0) return s;
    }
    try{
      var es=performance.getEntriesByType('resource');
      for(var j=es.length-1;j>=0;j--){
        var n=es[j].name;
        if(/\.(mp3|m4a|aac|wav|ogg|oga|opus|mp4|m3u8|webm|mpga)(\?|$)/i.test(n)) return n;
      }
    }catch(e){}
    return '';
  }
  function go(){
    if(done) return;
    var s=find();
    if(s){ done=true; media().forEach(function(m){ try{ m.pause(); }catch(e){} }); try{ if(window.__media) window.__media.pause(); }catch(e){} Probe.onSrc(tok,s); return; }
    if(!clicked && tries>=3){
      var b=document.querySelector('button[aria-label="הפעלת השיעור"]');
      if(b){ clicked=true; media().forEach(function(m){ m.muted=true; }); try{ Probe.allowPlay(tok); }catch(e){} setTimeout(function(){ b.click(); },300); }
    }
    if(++tries<50) setTimeout(go,400); else { done=true; Probe.onSrc(tok,''); }
  }
  go();
})();
