// Single-APK Embedded WhatsApp Gateway Worker Script
console.log("[Embedded WhatsApp] Initializing embedded gateway runtime...");

var currentQr = null;
var isConnected = false;
var statusText = "Embedded Service Initialized";
var userJid = null;

function setQrCode(qr) {
  currentQr = qr;
  isConnected = false;
  statusText = "Scan QR Code to Pair";
}

function setConnected(jid) {
  currentQr = null;
  isConnected = true;
  userJid = jid;
  statusText = "Connected as " + jid;
}

function getStatus() {
  return JSON.stringify({
    connected: isConnected,
    status: statusText,
    userJid: userJid,
    hasQr: currentQr !== null
  });
}

function getQr() {
  return JSON.stringify({
    qr: currentQr
  });
}
