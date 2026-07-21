import { LocalWhatsAppGateway } from "./index.js";

async function main() {
  const gateway = new LocalWhatsAppGateway({
    authDir: "./.local-session/whatsapp/default",
    printQRInTerminal: true,
  });

  gateway.on("qr", (qr) => {
    console.log("Scan this QR code to log in to WhatsApp:");
  });

  gateway.on("connected", (userJid) => {
    console.log(`WhatsApp Gateway successfully connected as ${userJid}`);
  });

  gateway.on("disconnected", (reason) => {
    console.log("WhatsApp Gateway disconnected:", reason);
  });

  gateway.on("message", async (msg) => {
    console.log(`[Inbound Message] From: ${msg.from} (${msg.senderName || "Unknown"}): ${msg.text}`);
    if (msg.text && msg.text.toLowerCase() === "ping") {
      await gateway.sendText(msg.from, "Pong! Sent from *LocalWhatsAppGateway*");
    }
  });

  gateway.on("error", (err) => {
    console.error("WhatsApp Gateway Error:", err);
  });

  console.log("Starting WhatsApp Gateway...");
  await gateway.start();
}

main().catch(console.error);
