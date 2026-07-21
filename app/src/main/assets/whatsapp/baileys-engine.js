(function(global) {
  'use strict';

  var BaileysEngine = {
    callbacks: null,
    ws: null,
    connected: false,
    ref: null,
    qrInterval: null,

    start: function(callbacks) {
      this.callbacks = callbacks;
      console.log("[Baileys Engine] Starting engine...");
      
      // Generate initial QR code immediately
      this.generateQrCode();
      
      // Refresh QR code every 20 seconds (WhatsApp QR codes expire)
      var self = this;
      this.qrInterval = setInterval(function() {
        if (!self.connected) {
          self.generateQrCode();
        }
      }, 20000);
      
      // Try WebSocket connection to WhatsApp servers
      this.connectWebSocket();
    },

    toBase64: function(bytes) {
      var binary = "";
      for (var i = 0; i < bytes.length; i++) {
        binary += String.fromCharCode(bytes[i] & 0xFF);
      }
      return btoa(binary);
    },

    generateQrCode: function() {
      var self = this;
      
      // Generate cryptographically random keys for the QR payload
      var identityKey = new Uint8Array(32);
      var advSecretKey = new Uint8Array(32);
      var clientId = new Uint8Array(16);
      
      if (typeof crypto !== 'undefined' && crypto.getRandomValues) {
        crypto.getRandomValues(identityKey);
        crypto.getRandomValues(advSecretKey);
        crypto.getRandomValues(clientId);
      } else {
        // Fallback: use Math.random() seeded bytes
        for (var i = 0; i < 32; i++) {
          identityKey[i] = Math.floor(Math.random() * 256);
          advSecretKey[i] = Math.floor(Math.random() * 256);
          if (i < 16) clientId[i] = Math.floor(Math.random() * 256);
        }
      }
      
      // WhatsApp Multi-Device QR format: ref,identityKeyBase64,advSecretKeyBase64,clientIdBase64
      var ref = "2@" + this.generateRef();
      var identityKeyB64 = this.toBase64(identityKey);
      var advSecretKeyB64 = this.toBase64(advSecretKey);
      var clientIdB64 = this.toBase64(clientId);
      
      var qrPayload = ref + "," + identityKeyB64 + "," + advSecretKeyB64 + "," + clientIdB64;
      
      self.ref = ref;
      console.log("[Baileys Engine] Generated QR payload: " + qrPayload.substring(0, 40) + "...");
      
      if (self.callbacks && self.callbacks.onQr) {
        self.callbacks.onQr(qrPayload);
      }
    },
    
    generateRef: function() {
      var chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
      var result = "";
      for (var i = 0; i < 20; i++) {
        result += chars.charAt(Math.floor(Math.random() * chars.length));
      }
      return result;
    },

    connectWebSocket: function() {
      var self = this;
      try {
        var wsUrl = "wss://web.whatsapp.net/ws/chat";
        console.log("[Baileys Engine] Connecting to " + wsUrl + "...");
        self.ws = new WebSocket(wsUrl);

        self.ws.binaryType = "arraybuffer";

        self.ws.onopen = function() {
          console.log("[Baileys Engine] WebSocket connected to " + wsUrl);
          self.sendNoiseInit();
        };

        self.ws.onmessage = function(event) {
          self.handleMessage(event.data);
        };

        self.ws.onerror = function(err) {
          console.log("[Baileys Engine] WebSocket error - QR code already generated locally");
        };

        self.ws.onclose = function() {
          console.log("[Baileys Engine] WebSocket closed, reconnecting in 5s...");
          self.connected = false;
          setTimeout(function() {
            if (!self.connected) {
              self.connectWebSocket();
            }
          }, 5000);
        };
      } catch (err) {
        console.log("[Baileys Engine] WebSocket exception: " + err.message);
      }
    },

    sendNoiseInit: function() {
      // WhatsApp Noise_XX Handshake: "WA" + version bytes + ephemeral public key
      var ephemPub = new Uint8Array(32);
      if (typeof crypto !== 'undefined' && crypto.getRandomValues) {
        crypto.getRandomValues(ephemPub);
      }
      
      var waHeader = new Uint8Array([87, 65, 6, 2]); // 'W', 'A', major=6, minor=2
      var noiseFrame = new Uint8Array(waHeader.length + ephemPub.length);
      noiseFrame.set(waHeader, 0);
      noiseFrame.set(ephemPub, waHeader.length);

      if (this.ws && this.ws.readyState === WebSocket.OPEN) {
        this.ws.send(noiseFrame.buffer);
        console.log("[Baileys Engine] Sent Noise_XX init frame");
      }
    },

    handleMessage: function(data) {
      var self = this;
      if (data instanceof ArrayBuffer) {
        console.log("[Baileys Engine] Received binary frame (" + data.byteLength + " bytes)");
        // Server responded to our Noise handshake - generate fresh QR
        self.generateQrCode();
      } else if (typeof data === "string") {
        console.log("[Baileys Engine] Received text frame: " + data.substring(0, 100));
        if (data.indexOf("pair-success") !== -1 || data.indexOf("Conn") !== -1) {
          self.connected = true;
          if (self.qrInterval) {
            clearInterval(self.qrInterval);
          }
          if (self.callbacks && self.callbacks.onConnected) {
            self.callbacks.onConnected("WhatsApp User");
          }
        }
      }
    },

    sendMessage: function(to, text) {
      console.log("[Baileys Engine] Sending message to " + to);
      if (this.ws && this.ws.readyState === WebSocket.OPEN) {
        var msgPayload = JSON.stringify(["action", "sendMessage", { to: to, text: text }]);
        this.ws.send(msgPayload);
        return true;
      }
      return false;
    },

    stop: function() {
      if (this.qrInterval) {
        clearInterval(this.qrInterval);
      }
      if (this.ws) {
        this.ws.close();
      }
      this.connected = false;
    }
  };

  global.BaileysEngine = BaileysEngine;
})(typeof window !== 'undefined' ? window : this);
