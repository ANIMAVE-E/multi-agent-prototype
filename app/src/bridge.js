/* Native bridge: Android SpeechRecognizer + TTS shims for the exact web UI.
   Only activates inside the Capacitor app; website behaviour untouched. */
(function () {
  var cap = window.Capacitor;
  if (!cap || !cap.isNativePlatform || !cap.isNativePlatform()) return;
  var Voice = cap.Plugins && cap.Plugins.Voice;
  if (!Voice) return;

  function SR() {
    this.lang = 'hi-IN'; this.continuous = false; this.interimResults = false;
    this.maxAlternatives = 1; this.onresult = null; this.onerror = null; this.onend = null;
    this._active = false;
    var self = this;
    Voice.addListener('result', function (d) {
      if (!self._active || !self.onresult) return;
      var alts = (d.alternatives && d.alternatives.length) ? d.alternatives : [{transcript: d.transcript || '', confidence: d.confidence || 0}];
      var result = {isFinal: !!d.isFinal, length: alts.length};
      alts.forEach(function (a, i) { result[i] = {transcript: a.transcript || '', confidence: a.confidence || 0}; });
      self.onresult({resultIndex: 0, results: [result]});
    });
    Voice.addListener('end', function () { if (self._active && self.onend) self.onend(); });
    Voice.addListener('error', function (d) {
      if (!self._active) return;
      if (self.onerror) self.onerror({error: (d && d.error) || 'network'});
      if (self.onend) self.onend();
    });
  }
  SR.prototype.start = function () {
    this._active = true;
    var self = this;
    Voice.start({lang: this.lang || 'hi-IN', maxAlternatives: this.maxAlternatives || 3}).catch(function (e) {
      if (self.onerror) self.onerror({error: 'not-allowed'});
      if (self.onend) self.onend();
    });
  };
  SR.prototype.stop = function () { Voice.stop().catch(function () {}); };
  SR.prototype.abort = function () { this._active = false; Voice.stop().catch(function () {}); };
  window.SpeechRecognition = SR;
  window.webkitSpeechRecognition = SR;

  var ttsSeq = 0, pending = {};
  Voice.addListener('ttsEnd', function (d) {
    var u = pending[d.id]; delete pending[d.id];
    if (u && u.onend) u.onend();
  });
  function Utterance(text) { this.text = text; this.lang = 'en-IN'; this.rate = 1; this.pitch = 1; this.voice = null; this.onend = null; this.onerror = null; }
  window.SpeechSynthesisUtterance = Utterance;
  window.speechSynthesis = {
    speak: function (u) {
      var id = 'u' + (++ttsSeq); pending[id] = u;
      Voice.speak({id: id, text: u.text, lang: u.lang || 'en-IN', rate: u.rate || 1}).catch(function () {
        delete pending[id]; if (u.onerror) u.onerror({error: 'synthesis-failed'}); else if (u.onend) u.onend();
      });
    },
    cancel: function () { pending = {}; Voice.cancelSpeak().catch(function () {}); },
    getVoices: function () { return [{lang: 'hi-IN', name: 'Hindi'}, {lang: 'en-IN', name: 'English (India)'}]; },
    speaking: false, pending: false, paused: false,
    pause: function () {}, resume: function () {}
  };
})();
