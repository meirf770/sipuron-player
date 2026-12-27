(function(){
  // Mark one story as heard on the site by pressing its own "heard" button in the list.
  var code=window.__mark, tries=0, clicked=false, opened=false;
  function pauseAll(){ document.querySelectorAll('audio,video').forEach(function(m){ try{ m.muted=true; m.pause(); }catch(e){} }); }
  function btn(){
    var as=document.querySelectorAll('a[href*="/SIPURON/'+code+'"]');
    for(var i=0;i<as.length;i++){
      var r=as[i].closest('.lv-lesson-row')||as[i].parentElement;
      var b=r&&r.querySelector('[class*="lv-lesson-status"]');
      if(b) return b;
    }
    return null;
  }
  function go(){
    pauseAll();
    var b=btn();
    if(!b){
      if(!opened){
        var bs=document.querySelectorAll('button');
        for(var i=0;i<bs.length;i++){ if((bs[i].textContent||'').indexOf('כל השיעורים')>=0){ bs[i].click(); opened=true; break; } }
      }
      if(++tries<40){ setTimeout(go,500); return; }
      Site.onMarkRow(code,'nobtn'); return;
    }
    if(/lv-lesson-status--done/.test(b.className)){ Site.onMarkRow(code,'ok'); return; }
    if(!clicked && tries>=4){ b.click(); clicked=true; }
    if(++tries<40){ setTimeout(go,500); return; }
    Site.onMarkRow(code,'noconfirm');
  }
  go();
})();
