@param String previous
<!doctype html><html lang="en" data-theme="light"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Restarting · Zalava</title>@template.ui.themeBoot()
<style>:root{--bg:#f7f5f0;--card:#ffffff;--border:#e4dfd5;--ink:#1c1917;--accent:#0f766e}:root[data-theme="dark"]{--bg:#141311;--card:#211f1c;--border:#312d28;--ink:#f5f2ec;--accent:#14b8a6}body{margin:0;background:var(--bg);color:var(--ink);font:.9375rem ui-sans-serif,system-ui,sans-serif;display:grid;place-items:center;min-height:100vh}main{background:var(--card);border:1px solid var(--border);border-radius:.875rem;padding:1.5rem;width:min(28rem,calc(100vw - 3rem));box-shadow:0 8px 22px rgb(0 0 0 / 8%)}h1{font-size:1.35rem;margin-top:0}p{line-height:1.55}progress{width:100%;height:.75rem;accent-color:var(--accent)}a{color:var(--accent)}button{font:inherit;padding:.5rem .9rem;border:1px solid var(--accent);border-radius:.5rem;background:var(--card);color:var(--accent);cursor:pointer}a:focus-visible,button:focus-visible{outline:2px solid var(--accent);outline-offset:3px}</style></head>
<body><main data-restart-previous="${previous}"><h1>Restarting Zalava</h1><progress aria-label="Restart in progress"></progress><p role="status" id="restart-message">Zalava is restarting. You’ll be taken to sign in when it is ready.</p><div id="restart-recovery" hidden><p>Your workspace data is retained. You can check again or return to sign in.</p><button type="button" id="retry">Check again</button> <a href="/login">Sign in</a></div></main>
<script>
(() => {
  const previous=document.querySelector('[data-restart-previous]').dataset.restartPrevious;
  const message=document.getElementById('restart-message'); const recovery=document.getElementById('restart-recovery');
  let deadline=Date.now()+180000; let stopped=false;
  function failed(text){stopped=true; message.textContent=text; recovery.hidden=false; document.querySelector('progress').hidden=true;}
  async function poll(){
    if(stopped)return;
    try { const response=await fetch('/restart-status?previous='+encodeURIComponent(previous),{cache:'no-store',credentials:'same-origin'});
      if(response.ok){const state=await response.json(); if(state.failed){failed('Zalava could not complete the restart. Check the application logs before retrying.'); return;}
        if(state.ready){location.replace('/login');return;}}
    }catch(error){ /* Temporary disconnect is expected during restart. */ }
    if(Date.now()>deadline){failed('Zalava is taking longer than expected to restart. Check again or inspect the application logs.');return;}
    setTimeout(poll,1000);
  }
  document.getElementById('retry').addEventListener('click',()=>{stopped=false;deadline=Date.now()+180000;recovery.hidden=true;document.querySelector('progress').hidden=false;message.textContent='Waiting for Zalava to be ready…';poll();});
  poll();
})();
</script></body></html>
