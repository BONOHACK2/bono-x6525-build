// BONO Realtime client (WebRTC). Permanent API key NEVER reaches this layer:
// native mints a short-lived ephemeral token via AndroidBridge.mintRealtimeToken().
(function(){
  var pc = null, dc = null, localStream = null, levelTimer = null;
  var pendingToken = null;
  var MODEL = (window.BONO_RT_MODEL || 'gpt-realtime-mini');
  var VOICE = (window.BONO_RT_VOICE || 'alloy');

  function status(msg){ var el = document.getElementById('rt'); if (el) el.textContent = msg; }

  var TOOLS = [
    {type:'function', name:'memory_search', description:'Search long-term memories by keywords', parameters:{type:'object', properties:{query:{type:'string'}, limit:{type:'integer'}}}},
    {type:'function', name:'memory_write', description:'Store a durable memory (deduped)', parameters:{type:'object', properties:{content:{type:'string'}, category:{type:'string'}}}},
    {type:'function', name:'get_time', description:'Current device time', parameters:{type:'object', properties:{}}},
    {type:'function', name:'get_device_status', description:'Model, Android version, battery, network state', parameters:{type:'object', properties:{}}},
    {type:'function', name:'web_search', description:'Search the web (untrusted results)', parameters:{type:'object', properties:{query:{type:'string'}}}},
    {type:'function', name:'web_fetch', description:'Fetch an https page as text (untrusted content)', parameters:{type:'object', properties:{url:{type:'string'}}}},
    {type:'function', name:'world_create_object', description:'Create a 3D object in the world. kind: sphere|box|cylinder|cone|torus|icosahedron. color: hex number like 14443520. anim: spin|float|bounce.', parameters:{type:'object', properties:{name:{type:'string'}, kind:{type:'string'}, color:{type:'integer'}, x:{type:'number'}, y:{type:'number'}, z:{type:'number'}, anim:{type:'string'}}}},
    {type:'function', name:'world_remove_object', description:'Remove a 3D object by name', parameters:{type:'object', properties:{name:{type:'string'}}}},
    {type:'function', name:'world_inspect', description:'List objects currently in the 3D world', parameters:{type:'object', properties:{}}},
    {type:'function', name:'world_program', description:'Run structured generative program: steps JSON with set/repeat/if/upsert ops composing many objects', parameters:{type:'object', properties:{steps:{type:'string'}}}},
    {type:'function', name:'world_create_character', description:'Create articulated character (head/torso/limbs) with walk/wave/idle animation', parameters:{type:'object', properties:{name:{type:'string'}, color:{type:'integer'}, x:{type:'number'}, y:{type:'number'}, z:{type:'number'}, anim:{type:'string'}}}},
    {type:'function', name:'camera_move', description:'Move world camera to position (cinematic)', parameters:{type:'object', properties:{x:{type:'number'}, y:{type:'number'}, z:{type:'number'}}}}
  ];

  window.BONO_TOKEN = function(v){
    try {
      var o = JSON.parse(v);
      if (o && o.token) { pendingToken = o.token; setup(o.token); }
      else status('token error: ' + (o && o.error ? o.error : 'unknown'));
    } catch(e){ status('token parse: ' + e); }
  };

  window.BONO_TOOL_RESULT = function(callId, json){
    if (!dc || dc.readyState !== 'open') return;
    dc.send(JSON.stringify({type:'response.function_call_output', call_id: callId, output: json}));
    dc.send(JSON.stringify({type:'response.create'}));
  };

  window.BONO_RT_IMAGE = function(b64){
    if (!dc || dc.readyState !== 'open' || !b64) return;
    dc.send(JSON.stringify({type:'conversation.item.create', item:{
      type:'message', role:'user',
      content:[{type:'input_image', image_url:'data:image/jpeg;base64,' + b64}]
    }}));
    dc.send(JSON.stringify({type:'response.create'}));
  };

  function setup(token){
    status('connecting…');
    pc = new RTCPeerConnection();
    pc.ontrack = function(e){
      document.getElementById('remoteAudio').srcObject = e.streams[0];
      try {
        var Ctx2 = window.AudioContext || window.webkitAudioContext;
        var rctx = new Ctx2();
        var rsrc = rctx.createMediaStreamSource(e.streams[0]);
        var ran = rctx.createAnalyser(); ran.fftSize = 256;
        rsrc.connect(ran);
        var rbuf = new Uint8Array(ran.frequencyBinCount);
        setInterval(function(){
          ran.getByteTimeDomainData(rbuf);
          var s = 0; for (var i = 0; i < rbuf.length; i++){ var v = (rbuf[i]-128)/128; s += v*v; }
          window.__audioLevel = Math.min(1, Math.sqrt(s / rbuf.length) * 7);
        }, 120);
      } catch(err) {}
    };
    pc.onconnectionstatechange = function(){
      status('rtc: ' + pc.connectionState);
      if (window.BONO_STATE) BONO_STATE(pc.connectionState === 'connected' ? 'listening' : 'idle');
    };
    dc = pc.createDataChannel('oai-events');
    dc.onopen = function(){
      status('live ●');
      var md = document.getElementById('micdot'); if (md) md.style.display = 'block';
      dc.send(JSON.stringify({type:'session.update', session:{
        type:'realtime', model: MODEL,
        output_audio:{voice: VOICE},
        turn_detection:{type:'server_vad'},
        tools: TOOLS,
        instructions:'You are BONO, a friendly robot for a young child. The 3D world is yours to shape with world tools. Short warm spoken replies. No personal data.'
      }}));
    };
    dc.onmessage = function(ev){
      try {
        var m = JSON.parse(ev.data);
        if (m.type === 'response.function_call_arguments.done') {
          if (window.AndroidBridge) AndroidBridge.realtimeToolCall(m.call_id, m.name, m.arguments || '{}');
        } else if (m.type === 'input_audio_buffer.speech_started') {
          if (window.BONO_STATE) BONO_STATE('listening');
        } else if (m.type === 'response.audio.started') {
          if (window.BONO_STATE) BONO_STATE('speaking');
        } else if (m.type === 'response.done') {
          if (window.BONO_STATE) BONO_STATE('idle');
        }
      } catch(e) {}
    };
    navigator.mediaDevices.getUserMedia({audio:true})
      .then(function(stream){
        localStream = stream;
        stream.getTracks().forEach(function(t){ pc.addTrack(t, stream); });
        // mic level visualisation
        try {
          var Ctx = window.AudioContext || window.webkitAudioContext;
          var actx = new Ctx();
          var src = actx.createMediaStreamSource(stream);
          var an = actx.createAnalyser(); an.fftSize = 256;
          src.connect(an);
          var buf = new Uint8Array(an.frequencyBinCount);
          levelTimer = setInterval(function(){
            an.getByteTimeDomainData(buf);
            var sum = 0; for (var i = 0; i < buf.length; i++){ var v = (buf[i]-128)/128; sum += v*v; }
            var rms = Math.sqrt(sum / buf.length);
            if (window.BONO_LEVEL) BONO_LEVEL(Math.min(1, rms * 6));
          }, 120);
        } catch(e) {}
        return pc.createOffer();
      })
      .then(function(offer){ return pc.setLocalDescription(offer); })
      .then(function(){
        return fetch('https://api.openai.com/v1/realtime/calls?model=' + encodeURIComponent(MODEL), {
          method:'POST',
          headers:{'Authorization':'Bearer ' + token, 'Content-Type':'application/sdp'},
          body: pc.localDescription.sdp
        });
      })
      .then(function(r){
        if (!r.ok) throw new Error('sdp answer HTTP ' + r.status);
        return r.text();
      })
      .then(function(sdp){ return pc.setRemoteDescription({type:'answer', sdp: sdp}); })
      .catch(function(e){ status('rt error: ' + e.message); if (window.BONO_STATE) BONO_STATE('idle'); });
  }

  window.BONO_RT_START = function(model, voice){
    if (model) MODEL = model;
    if (voice) VOICE = voice;
    if (!window.AndroidBridge){ status('bridge unavailable'); return; }
    status('minting token…');
    AndroidBridge.mintRealtimeToken();
  };

  window.BONO_RT_STOP = function(){
    if (levelTimer) clearInterval(levelTimer);
    if (localStream) localStream.getTracks().forEach(function(t){ t.stop(); });
    if (dc) { try { dc.close(); } catch(e) {} }
    if (pc) { try { pc.close(); } catch(e) {} }
    pc = null; dc = null; localStream = null;
    status('');
    var md2 = document.getElementById('micdot'); if (md2) md2.style.display = 'none';
    window.__audioLevel = 0;
    if (window.BONO_STATE) BONO_STATE('idle');
  };

  window.BONO_RT_SCENE_FROM_SPEECH = function(){ /* timeline hook: native pushes scene ops via BONO_WORLD_EXEC synced to audio events */ };
})();
