// Executed once on the verified local page. Only the live form can initiate a request.
(() => {
  if (!window.NovaApartment || !window.NovaChat || !window.StarHome) return false;
  const el = id => document.getElementById(id);
  document.querySelector('h1').textContent = 'Star & Nova';
  document.title = 'Starpartment';
  el('homeNote').textContent = 'Star & Nova V1 · Drag to orbit, pinch to zoom';
  document.querySelector('[data-page="dailyLife"]').click();
  if (window.auraReduceMotion && !el('quietMotion').checked) el('quietMotion').click();
  const info = document.createElement('p');
  info.setAttribute('role','status');
  el('liveAsk').before(info);
  info.textContent = 'Local replies only. Enable Chat with Nova in apartment settings for live replies.';
  window.addEventListener('message', event => {
    if (event.data !== 'aura.nova.v1' || !event.ports[0]) return;
    const port = event.ports[0];
    let job;
    const explain = () => { info.textContent = 'Send shares your message and Nova’s current activity with OpenAI through Aura. API charges may apply.'; };
    explain();
    port.onmessage = ({data}) => {
      let answer;
      try { answer = JSON.parse(data); } catch { return; }
      if (!job || job.turn !== answer.turn) return;
      if (answer.error) info.textContent = answer.error;
      job.finish(answer.error ? null : {text:answer.text, style:answer.style});
    };
    NovaChat.connect(({prompt,state,turn,signal}) => new Promise(resolve => {
      explain();
      const {room,station,held,activity,seated,reading,music} = state;
      const cancel = () => {
        if (job?.turn !== turn) return;
        port.postMessage(JSON.stringify({turn,cancel:true}));
        job.finish(null);
      };
      const timer = setTimeout(() => {
        info.textContent = 'Nova took too long to reply. Try again.';
        cancel();
      }, 50000);
      job = {turn,finish(value) {
        clearTimeout(timer);
        signal.removeEventListener('abort',cancel);
        job = null;
        resolve(value);
      }};
      signal.addEventListener('abort',cancel,{once:true});
      port.postMessage(JSON.stringify({turn,prompt,state:{room,station,held,activity,seated,reading,music}}));
    }));
  });
  return true;
})()
