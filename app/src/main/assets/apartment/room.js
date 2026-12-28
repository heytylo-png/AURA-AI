// The verified V1 page owns simulation, speech, and interaction state. Reuse
// its canvas, forms, and controls so changing the layout never resets a route.
(() => {
  'use strict';
  const byId = id => document.getElementById(id);
  const paths = {
    camera: '<path d="M3 6.8h3.3L8.5 4h7l2.2 2.8H21a1.5 1.5 0 0 1 1.5 1.5v10.2A1.5 1.5 0 0 1 21 20H3a1.5 1.5 0 0 1-1.5-1.5V8.3A1.5 1.5 0 0 1 3 6.8Z"/><circle cx="12" cy="13" r="4.2"/>',
    down: '<path d="m5 9 7 7 7-7"/>', up: '<path d="M12 20V4m-7 7 7-7 7 7"/>',
    plus: '<path d="M12 4v16M4 12h16"/>', close: '<path d="m6 6 12 12M6 18 18 6"/>',
    next: '<path d="m9 5 7 7-7 7"/>', back: '<path d="m15 5-7 7 7 7"/>',
    moon: '<path fill="currentColor" stroke="none" d="M13 1a11 11 0 1 0 10 14C13 20 5 8 13 1ZM19 2l.9 3.6L23.5 7l-3.6 1.1L19 12l-1.2-3.9L14 7l3.8-1.4z"/>',
    star: '<path fill="currentColor" stroke="none" d="M10 0C11.5 8.6 13.8 10.2 21 12c-7.9 1.7-9.4 3.2-11 12C8.4 15.2 6.9 13.7 0 12 7.2 10.2 8.5 8.6 10 0ZM20 0l.9 3 3 1-3 1-.9 3-1-3-3-1 3-1z"/>',
    history: '<path d="M3 5v5h5M3.5 10a9 9 0 1 1 .6 6M12 7v6l3.6 2"/>',
    book: '<path d="M12 6Q7 3 2 5v14q5-2 10 1 5-3 10-1V5q-5-2-10 1Zm0 0v14"/>',
    music: '<path d="M9 17V5l12-3v13M9 9l12-3"/><ellipse cx="5.5" cy="18" rx="3.5" ry="3"/><ellipse cx="17.5" cy="16" rx="3.5" ry="3"/>',
    pip: '<rect x="3" y="6" width="18" height="13" rx="4"/><path d="M6 20v1m12-1v1M7 3h10m-9 8v1m8-1v1m-6 2q2 2 4 0"/>',
    talk: '<path d="M6 18H4a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2h-9l-5 4zM7 9h10M7 13h6"/>',
    controls: '<path d="M3 7h7m4 0h7M3 17h2m5 0h11"/><circle cx="12" cy="7" r="2.3"/><circle cx="7.5" cy="17" r="2.3"/>',
    home: '<path d="M2 11 12 3l10 8m-18-1v11h6v-7h4v7h6V10"/>',
    leave: '<path d="M10 4H4v16h6m-1-8h12m-5-5 5 5-5 5"/>'
  };
  const icon = name => '<svg viewBox="0 0 24 24" aria-hidden="true">'+paths[name]+'</svg>';
  const button = (label, glyph) => {
    const node = document.createElement('button');
    node.type = 'button';
    if (glyph) node.innerHTML = icon(glyph);
    node.append(label);
    return node;
  };

  window.mountApartment = info => {
    const app = document.createElement('section');
    app.id = 'app';
    app.innerHTML = [
      '<div id="stage"></div><div id="shade"></div>',
      '<div id="front"><header><div><div class="kicker">'+icon('star')+'Starpartment</div><h1 id="place"></h1></div>',
      '<button id="camera" aria-label="Change camera view" aria-haspopup="dialog">'+icon('camera')+icon('down')+'</button></header>',
      '<footer><div id="speech"></div><div id="notice" role="status" hidden></div>',
      '<div id="bar"><button id="actions" aria-label="Activities and history" aria-haspopup="dialog">'+icon('plus')+'</button>',
      '<button id="enableNova" hidden>Enable Chat with Nova '+icon('next')+'</button></div></footer></div>',
      '<dialog id="sheet" aria-labelledby="sheetTitle"><div id="drawer"><div id="sheetHead">',
      '<button id="sheetBack" aria-label="Back">'+icon('back')+'</button><h2 id="sheetTitle"></h2>',
      '<button id="close" aria-label="Close" autofocus>'+icon('close')+'</button></div>',
      '<div id="sheetContent"><div id="items"></div><div id="panels"></div></div></div></dialog>'
    ].join('');
    const original = document.querySelector('main');
    document.body.append(app);
    const sheet = byId('sheet'), items = byId('items'), panels = byId('panels');
    const canvas = byId('scene'), form = byId('liveAsk'), input = byId('livePrompt');
    const bubble = byId('bubble'), notice = byId('notice');
    byId('stage').append(byId('viewport'));
    byId('speech').append(bubble, byId('stopTurn'));
    byId('bubbleName').before(...['moon','star'].map(symbol => {
      const badge = document.createElement('span');
      badge.className = symbol;
      badge.innerHTML = icon(symbol);
      return badge;
    }));
    byId('bar').append(form);
    byId('bar').before(info);
    info.id = 'chatInfo';
    byId('submitAsk').innerHTML = icon('up');
    byId('submitAsk').setAttribute('aria-label', 'Send to Nova');
    byId('dropAsk').setAttribute('aria-label', 'Cancel request');
    input.placeholder = 'Message Nova…';
    input.rows = 1;
    input.setAttribute('aria-describedby', 'chatInfo');
    original.hidden = true;
    document.body.classList.add('inRoom');

    // A WebView can give viewport units a height of zero after the original
    // in-flow page is hidden. The fixed room still has its real pixel bounds.
    // Follow that box and intersect it with the visible area when zoomed or
    // typing. Ignore empty viewport reports during keyboard transitions.
    function fitRoom() {
      const {width, height} = app.getBoundingClientRect();
      if (width <= 0 || height <= 0) return;
      const vv = window.visualViewport;
      let left = 0, top = 0, w = width, h = height;
      if (vv && vv.width >= 120 && vv.height >= 120) {
        const x = Math.max(0, vv.offsetLeft);
        const y = Math.max(0, vv.offsetTop);
        if (x + 120 <= width && y + 120 <= height) {
          left = x;
          top = y;
          w = Math.min(width - x, vv.width);
          h = Math.min(height - y, vv.height);
        }
      }
      app.style.setProperty('--view-x', left+'px');
      app.style.setProperty('--view-y', top+'px');
      app.style.setProperty('--view-width', w+'px');
      app.style.setProperty('--view-height', h+'px');
      app.classList.toggle('short', h <= 540);
      app.classList.toggle('compact', h <= 300);
      app.classList.toggle('wide', w >= 560 && w > h);
    }
    new ResizeObserver(fitRoom).observe(app);
    window.visualViewport?.addEventListener('resize', fitRoom);
    window.visualViewport?.addEventListener('scroll', fitRoom);
    fitRoom();

    // Only this separate, local channel can open app destinations. No chat
    // message or provider response is ever interpreted as a navigation action.
    let navigation;
    window.addEventListener('message', event => {
      if (event.data !== 'aura.navigation.v1' || !event.ports[0] || navigation) return;
      navigation = event.ports[0];
    });
    function go(destination) {
      close();
      if (navigation) navigation.postMessage(destination);
      else note('Navigation is unavailable. Use Android Back to return to Aura.');
    }
    byId('enableNova').onclick = () => go('settings');
    let timer;
    function note(message) {
      clearTimeout(timer);
      notice.textContent = message;
      notice.hidden = !message;
      if (message) timer = setTimeout(() => { notice.hidden = true; }, 4200);
    }
    function updateChat() {
      byId('enableNova').hidden = !form.hidden;
      const waiting = NovaChat.pending;
      byId('submitAsk').hidden = waiting;
      byId('submitAsk').disabled = waiting;
      input.readOnly = waiting;
      form.classList.toggle('pending', waiting);
      if (!waiting && !input.value) input.style.height = '';
    }
    const chatChanges = new MutationObserver(updateChat);
    [form, byId('dropAsk')].forEach(el => chatChanges.observe(el, {attributes:true, attributeFilter:['hidden']}));
    updateChat();
    input.addEventListener('input', () => {
      input.style.height = 'auto';
      input.style.height = Math.min(input.scrollHeight, 106)+'px';
    });
    // V1 clears the successful draft after the pending flag changes.
    const send = form.onsubmit;
    form.onsubmit = async event => {
      await send.call(form, event);
      updateChat();
    };
    form.addEventListener('submit', event => {
      if (!input.value.trim() || !NovaChat.connected || NovaChat.pending) {
        event.preventDefault();
        event.stopImmediatePropagation();
        if (!input.value.trim()) input.focus();
      } else if (scene && scene.key !== 'novaV1') {
        event.preventDefault();
        event.stopImmediatePropagation();
        note('Let the scene finish, then send your message.');
      } else {
        note('');
      }
    }, true);

    // Use a modal sheet so the moving room behind it cannot take focus or
    // receive stray taps. Park existing panels intact between visits.
    const parked = document.createElement('div');
    original.append(parked);
    const history = byId('historyLabel').parentElement;
    const extras = byId('tools').querySelector(':scope > .controls');
    const advanced = byId('tools').querySelector('.showTools');
    const historyPanel = document.createElement('section');
    historyPanel.id = 'roomHistory';
    historyPanel.append(byId('lines'), byId('clearTalk'));
    // V1 still updates the count on every line, including while the sheet is closed.
    history.hidden = true;
    byId('conversation').querySelector('h2').textContent = 'Offline scenes';
    byId('askForm').querySelector('p').textContent = 'Offline commands and scripted replies';
    byId('novaPanel').querySelector('h2').textContent = 'Local replies';
    const display = document.createElement('div');
    display.className = 'controls';
    display.append(byId('lighting'), byId('voiceOption'), byId('novaTake'));
    const offline = document.createElement('div');
    offline.className = 'page';
    offline.append(byId('novaPanel'), byId('starV1'), byId('conversation'));
    const objects = document.createElement('div');
    objects.append(advanced);
    parked.append(display, offline, historyPanel, objects, extras);
    const stack = [];
    function clearPanel() {
      for (const panel of [...panels.children]) {
        if (panel.id === 'settings') panel.hidden = true;
        parked.append(panel);
      }
      items.replaceChildren();
    }
    function close() {
      if (sheet.open) sheet.close();
      clearPanel();
      stack.length = 0;
      updatePlace();
    }
    function draw() {
      const {title, fill} = stack.at(-1);
      clearPanel();
      byId('sheetBack').hidden = stack.length < 2;
      byId('sheetTitle').textContent = title;
      fill();
      fitRoom();
      if (!sheet.open) sheet.showModal();
      byId('sheetContent').scrollTop = 0;
      byId('close').focus({preventScroll:true});
    }
    function page(title, fill) {
      stack.push({title,fill});
      draw();
    }
    function row(label, symbol, run) {
      const node = button(label, symbol);
      node.className = 'option';
      node.insertAdjacentHTML('beforeend', icon('next'));
      node.onclick = run;
      items.append(node);
    }
    function panel(title, ...nodes) {
      page(title, () => {
        for (const node of nodes) {
          node.hidden = false;
          panels.append(node);
        }
      });
    }
    function back() {
      if (sheet.open) {
        if (stack.length > 1) { stack.pop(); draw(); }
        else close();
      } else if (app.classList.contains('bare')) toggleControls();
      else if (pipCorner.active) byId('pipBack').click();
      else return false;
      return true;
    }
    window.apartmentBack = back;
    byId('close').onclick = close;
    byId('sheetBack').onclick = back;
    sheet.addEventListener('cancel', e => { e.preventDefault(); back(); });
    sheet.addEventListener('click', e => { if (e.target === sheet) close(); });
    function toggleControls() {
      const bare = app.classList.toggle('bare');
      canvas.setAttribute('aria-label', bare ? 'Show apartment controls' : '3D apartment. Tap to hide controls or drag to look around.');
    }
    canvas.tabIndex = 0;
    canvas.addEventListener('keydown', e => {
      if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); toggleControls(); }
    });
    // Keep the original gaze, object picking, drag and pinch handlers.
    canvas.addEventListener('pointerup', () => {
      if (dragged || points.size || sheet.open) return;
      if (document.activeElement === input) { input.blur(); return; }
      if (app.classList.contains('bare') || !pipCorner.active) toggleControls();
    });
    function updatePlace() {
      const room = pipCorner.active ? 'Kitchen' : portrait ? roomOf(portrait) :
        followActor ? roomOf(byId('nav_actor').value) :
        ['Apartment','Living room','Star’s room','Nova’s room','Kitchen','Dining area','Bathroom','Entrance'][Number(focus)] || 'Apartment';
      if (byId('place').textContent !== room) byId('place').textContent = room;
    }
    updatePlace();
    setInterval(() => { if (!document.hidden) updatePlace(); }, 500);


    // Cache small, local-only previews on the first visit to the camera sheet.
    // Render synchronously and restore the current camera before the next paint.
    const shots = [
      ['Nova','shotNova','moon'], ['Star','shotStar','star'], ['Room','shotRoom','home']
    ];
    const thumbnails = new Map();
    function makePreviews() {
      if (pipCorner.active || thumbnails.size === shots.length || !novaActor.ready() ||
          !Object.values(charGPU.star.tex).every(texture => texture.ready)) return;
      const saved = {portrait, portraitYaw, portraitLast, novaWide, orbitOffset,
        followActor, focus, yaw, pitch, zoom};
      try {
        for (const [label,id] of shots) {
          portrait = id === 'shotRoom' ? null : id === 'shotStar' ? 'star' : 'nova';
          followActor = novaWide = false;
          focus = !portrait;
          orbitOffset = 0;
          if (portrait) {
            const a = navActors[portrait];
            portraitYaw = a.visual?.yaw ?? a.yaw ?? 0;
            pitch = .03;
            zoom = 1.12;
          } else {
            pitch = .34;
            yaw = .2;
            zoom = 1.9;
          }
          render();
          const thumb = document.createElement('canvas');
          thumb.width = 200;
          thumb.height = 226;
          thumb.setAttribute('aria-hidden','true');
          const scale = Math.max(thumb.width/canvas.width, thumb.height/canvas.height);
          const w = canvas.width*scale, h = canvas.height*scale;
          thumb.getContext('2d').drawImage(canvas,(thumb.width-w)/2,(thumb.height-h)/2,w,h);
          thumbnails.set(label, thumb);
        }
      } catch {
        // The icon buttons remain usable if a device cannot allocate previews.
        thumbnails.clear();
      } finally {
        ({portrait, portraitYaw, portraitLast, novaWide, orbitOffset,
          followActor, focus, yaw, pitch, zoom} = saved);
        render();
      }
    }
    function choose(id) {
      close();
      byId(id).click();
      updatePlace();
    }
    byId('camera').onclick = () => page('Camera', () => {
      const views = document.createElement('div');
      views.className = 'views';
      makePreviews();
      for (const [label,id,glyph] of shots) {
        const thumb = thumbnails.get(label);
        const node = button(label, thumb ? null : glyph);
        if (thumb) node.prepend(thumb);
        node.setAttribute('aria-pressed', String(!pipCorner.active &&
          (id === 'shotRoom' ? !portrait : id === 'shotNova' ? portrait === 'nova' : portrait === 'star')));
        node.onclick = () => choose(id);
        views.append(node);
      }
      items.append(views);
      row('Nova · Full body','moon', () => choose('shotWide'));
      row('More views','camera', () => panel('More views', extras));
    });
    function options() {
      page('More options', () => {
        row('Daily life','home', () => panel('Daily life', byId('dailyLife')));
        row('Voice and display','controls', () => panel('Voice and display', display, byId('settings')));
        row('Offline scenes and commands','talk', () => panel('Offline activities', offline));
        row('Objects and movement','camera', () => {
          advanced.open = true;
          panel('Objects and movement', objects);
        });
        row('Apartment settings','controls', () => go('settings'));
        row('Classic apartment','home', () => go('classic'));
      });
    }
    byId('actions').onclick = () => page('In the apartment', () => {
      const label = byId('bookLabel').textContent;
      row(label === 'Read on couch' ? 'Read on the couch' : label, 'book', () => {
        choose('readBook');
        note(byId('novaState').textContent);
      });
      row(watching ? 'Stop music box scene' : 'The music box','music', () => {
        if (pipCorner.active) byId('pipBack').click();
        const before = !!watching;
        choose('watchMusic');
        if (navigation && before !== !!watching) {
          navigation.postMessage(watching ? 'scene.music.start' : 'scene.music.stop');
        }
        if (!watching) note(byId('watchNote').textContent);
      });
      row(pipCorner.active ? 'Leave Pip' : 'Visit Pip','pip', () => {
        choose('visitPip');
        if (!pipCorner.active) note(byId('novaState').textContent);
      });
      row('Chat history','history', () => {
        panel('Chat history',historyPanel);
        byId('lines').scrollTop = byId('lines').scrollHeight;
      });
      row('Star chat','star', () => go('starChat'));
      row('More options','controls', options);
      row('Leave apartment','leave', () => go('more'));
    });
    // Close the sheet for actions that need the scene in view.
    const watch = new Set(['portrait_star','portrait_nova','living','iso','top','starroom',
      'novaroom','kitchen','dining','bathroom','entrance','pipReturn','novaTake','watchMusic',
      'playTalk','svScene','svAsk','svGlare','svView','idea','doing','heard','recallMoment',
      'novaMood','askLocation','askActivity','askHands','askMusic','nav_go','nav_action',
      'nav_place','follow_actor','say_star','say_nova','react','traffic_demo']);
    panels.addEventListener('click', e => {
      const btn = e.target.closest('button');
      if (btn && (watch.has(btn.id) || btn.closest('#examples'))) close();
    });
    panels.addEventListener('submit', e => {
      if (e.target.id === 'askForm' || e.target.id === 'tryLine') close();
    });
    byId('shotNova').click();
    updatePlace();
  };
})();
