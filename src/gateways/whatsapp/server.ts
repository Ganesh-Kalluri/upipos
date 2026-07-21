import http from "node:http";
import path from "node:path";
import { LocalWhatsAppGateway } from "./gateway.js";

export interface GatewayServerOptions {
  port?: number;
  authDir?: string;
  printQRInTerminal?: boolean;
}

export function startWhatsAppGatewayServer(options: GatewayServerOptions = {}) {
  const port = options.port ?? 4445;
  const baseDir = process.env.HOME || process.cwd();
  const authDir = options.authDir ?? path.join(baseDir, ".local-session", "whatsapp", "default");

  const gateway = new LocalWhatsAppGateway({
    authDir: authDir,
    printQRInTerminal: options.printQRInTerminal ?? true,
  });

  let currentQr: string | null = null;
  let isConnected = false;
  let statusText = "Disconnected";
  let userJid: string | null = null;

  gateway.on("qr", (qr) => {
    currentQr = qr;
    isConnected = false;
    statusText = "Waiting for QR scan";
    console.log("[WhatsApp Server] New QR code generated. Ready for scanning.");
  });

  gateway.on("connected", (jid) => {
    currentQr = null;
    isConnected = true;
    userJid = jid;
    statusText = `Connected as ${jid}`;
    console.log(`[WhatsApp Server] Connected as ${jid}`);
  });

  gateway.on("disconnected", (reason) => {
    currentQr = null;
    isConnected = false;
    statusText = `Disconnected: ${reason.errorText || reason.statusCode || "Unknown"}`;
    console.log("[WhatsApp Server] Disconnected:", reason);
  });

  gateway.on("error", (err) => {
    console.error("[WhatsApp Server] Error:", err);
  });

  gateway.start().catch((err) => {
    console.error("[WhatsApp Server] Start failed:", err);
  });

  const server = http.createServer(async (req, res) => {
    res.setHeader("Access-Control-Allow-Origin", "*");
    res.setHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
    res.setHeader("Access-Control-Allow-Headers", "Content-Type");

    if (req.method === "OPTIONS") {
      res.writeHead(200);
      res.end();
      return;
    }

    const url = new URL(req.url || "/", `http://${req.headers.host || "localhost"}`);

    if (req.method === "GET" && url.pathname === "/status") {
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end(
        JSON.stringify({
          connected: isConnected,
          status: statusText,
          userJid,
          hasQr: currentQr !== null,
        }),
      );
      return;
    }

    if (req.method === "GET" && url.pathname === "/qr") {
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end(
        JSON.stringify({
          qr: currentQr,
        }),
      );
      return;
    }

    if (req.method === "POST" && url.pathname === "/send") {
      let body = "";
      req.on("data", (chunk) => (body += chunk));
      req.on("end", async () => {
        try {
          const payload = JSON.parse(body);
          if (!payload.to || !payload.text) {
            res.writeHead(400, { "Content-Type": "application/json" });
            res.end(JSON.stringify({ error: "Missing 'to' or 'text' parameter" }));
            return;
          }

          const result = await gateway.sendText(payload.to, payload.text);
          res.writeHead(200, { "Content-Type": "application/json" });
          res.end(JSON.stringify({ success: true, messageId: result.key?.id }));
        } catch (err) {
          res.writeHead(500, { "Content-Type": "application/json" });
          res.end(JSON.stringify({ error: String(err) }));
        }
      });
      return;
    }

    if (req.method === "POST" && url.pathname === "/logout") {
      try {
        await gateway.stop();
        currentQr = null;
        isConnected = false;
        statusText = "Logged out. Generating new QR code...";
        gateway.start().catch((err) => console.error(err));
        res.writeHead(200, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ success: true }));
      } catch (err) {
        res.writeHead(500, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ error: String(err) }));
      }
      return;
    }

    res.writeHead(404, { "Content-Type": "application/json" });
    res.end(JSON.stringify({ error: "Not Found" }));
  });

  process.on("uncaughtException", (err) => {
    console.error("[WhatsApp Server] Uncaught Exception:", err);
  });

  process.on("unhandledRejection", (reason) => {
    console.error("[WhatsApp Server] Unhandled Rejection:", reason);
  });

  server.on("error", (err) => {
    console.error("[WhatsApp Server] HTTP Server Listen Error:", err);
  });

  server.listen(port, "0.0.0.0", () => {
    console.log(`[WhatsApp Server] HTTP API server listening on http://0.0.0.0:${port}`);
  });

  return { gateway, server };
}

startWhatsAppGatewayServer({ port: 4445 });

