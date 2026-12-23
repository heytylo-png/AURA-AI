// Executed once on the verified local page. Only the live form can initiate a request.
(() => {
  if (!window.NovaApartment || !window.NovaChat || !window.StarHome) return false;
  const el = id => document.getElementById(id);
  document.title = 'Starpartment';
  if (window.auraReduceMotion && !el('quietMotion').checked) el('quietMotion').click();
  const info = document.createElement('p');
  info.setAttribute('role', 'status');
  const explain = () => {
    info.classList.remove('problem');
    info.textContent = 'Send shares your message and Nova’s activity with OpenAI. API charges may apply.';
  };
  const problem = message => {
    info.classList.add('problem');
    info.textContent = message;
  };
  window.mountApartment(info);
  window.addEventListener('message', event => {
    if (event.data !== 'aura.nova.v1' || !event.ports[0]) return;
    const port = event.ports[0];
    let job;
    explain();
    port.onmessage = ({data}) => {
      let answer;
      try { answer = JSON.parse(data); } catch { return; }
      if (!job || job.turn !== answer.turn) return;
      if (answer.error) problem(answer.error);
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
        problem('Nova took too long to reply. Try again.');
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
