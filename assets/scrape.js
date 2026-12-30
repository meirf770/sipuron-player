(function(){
  var CO=window.__course||'SIPURON', SEL='a[href*="/s/98808/'+CO+'/"]';
  function pauseAll(){ document.querySelectorAll('audio,video').forEach(function(m){ try{ m.muted=true; m.pause(); }catch(e){} }); }
  function marked(e){
    var t=(e.getAttribute('alt')||'')+' '+(e.getAttribute('aria-label')||'')+' '+(e.getAttribute('title')||'');
    if(e.tagName && e.tagName.toLowerCase()==='title') t+=' '+(e.textContent||'');
    return /unmark|completed|הושלם|נצפה/i.test(t);
  }
  function heard(a){
    var row=a.closest('.lv-lesson-row');
    if(row){ var st=row.querySelector('[class*="lv-lesson-status"]'); if(st) return /lv-lesson-status--done/.test(st.className); }
    var node=a;
    for(var k=0;k<4;k++){
      node=node.parentElement; if(!node) break;
      if(node.querySelectorAll(SEL).length>1) break;
      if(/unmark lesson as completed/i.test(node.innerHTML||'')) return true;
      var all=node.querySelectorAll('img,svg,title,button,i,span,[role=img]');
      for(var j=0;j<all.length;j++){ if(!a.contains(all[j]) && marked(all[j])) return true; }
    }
    return false;
  }
  function collect(){
    var out=[], seen={};
    document.querySelectorAll(SEL).forEach(function(a){
      var h=a.getAttribute('href')||'';
      if(h.indexOf('accessibility')>=0) return;
      var t=(a.textContent||'').replace(/\s+/g,' ').trim();
      if(!t || /PDF/.test(t)) return;
      var m=t.match(/(\d{1,2}:\d{2}(?::\d{2})?)\)?\s*$/);
      var dur=m?m[1]:'';
      var title=t.replace(/[\s·]*\(?\d{1,2}:\d{2}(?::\d{2})?\)?\s*$/,'').replace(/[\s·]*אודיו[\s·]*$/,'').replace(/[\s·]+$/,'').trim();
      if(!title) return;
      var url; try{ url=new URL(h, location.href).href.split('#')[0]; }catch(e){ return; }
      if(seen[url]) return; seen[url]=1;
      var nm=title.match(/^(\d+)\s*\./);
      var c=heard(a)?1:0;
      out.push({u:url, t:title, d:dur, n:nm?parseInt(nm[1],10):null, c:c});
    });
    if(CO!=='SIPURON'){ var N=out.length; out.forEach(function(x,i){ x.n=N-i; }); }
    return out;
  }
  var tries=0, clicked=false, lastSig='', stable=0;
  function go(){
    pauseAll();
    var list=collect();
    if(list.length<5){
      if(!clicked){
        var bs=document.querySelectorAll('button');
        for(var i=0;i<bs.length;i++){ if((bs[i].textContent||'').indexOf('כל השיעורים')>=0){ bs[i].click(); clicked=true; break; } }
      }
      if(++tries<40){ setTimeout(go,500); return; }
      Site.onList(JSON.stringify(list)); return;
    }
    // The site draws the heard marks a moment after the list: wait until they stop changing.
    var sig=list.length+':'+list.filter(function(x){return x.c;}).length;
    if(sig===lastSig) stable++; else { stable=0; lastSig=sig; }
    if(stable<6 && ++tries<60){ setTimeout(go,500); return; }
    Site.onList(JSON.stringify(list));
    try{
      var as=document.querySelectorAll(SEL), dbg='';
      for(var q=0;q<as.length && dbg.length<6000;q++){
        var tx=as[q].textContent||''; if(!/^\s*3(6|7)\d\./.test(tx)) continue;
        var nd=as[q]; for(var k=0;k<3 && nd.parentElement;k++) nd=nd.parentElement;
        dbg+=nd.outerHTML.replace(/\s+/g,' ').slice(0,1500)+'\n---\n';
      }
      Site.onDebug(dbg);
    }catch(e){}
  }
  go();
})();
