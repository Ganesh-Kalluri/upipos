import { Boom } from "@hapi/boom";
import { DisconnectReason, type WASocket } from "@whiskeysockets/baileys";
import qrcode from "qrcode-terminal";
import { initLocalAuthState, resolveAuthDir, clearAuthSession } from "./auth-store.js";
import { createWhatsAppSocket } from "./session.js";
import { registerGatewaySocket, unregisterGatewaySocket } from "./connection-controller-registry.js";
import type { WhatsAppGatewayConfig } from "./types.js";

const POST_PAIRING_RESTART_STATUS = 515;

export interface ConnectionControllerCallbacks {
  onQR?: (qr: string, asciiQr?: string) => void;
  onConnected?: (userJid: string) => void;
  onDisconnected?: (reason: { statusCode?: number; isLoggedOut: boolean; errorText?: string }) => void;
  onError?: (err: Error) => void;
}

export class ConnectionController {
  private socket: WASocket | null = null;
  private config: WhatsAppGatewayConfig;
  private callbacks: ConnectionControllerCallbacks;
  private isExplicitStop = false;
  private reconnectAttempts = 0;
  private connectionId: string;

  constructor(config: WhatsAppGatewayConfig, callbacks: ConnectionControllerCallbacks) {
    this.config = config;
    this.callbacks = callbacks;
    this.connectionId = `wa-${Date.now()}`;
  }

  public get activeSocket(): WASocket | null {
    return this.socket;
  }

  public async start(): Promise<void> {
    this.isExplicitStop = false;
    const authDir = resolveAuthDir(this.config.authDir);

    const { state, saveCreds } = await initLocalAuthState(authDir);

    const socket = await createWhatsAppSocket({
      authState: state,
      logLevel: this.config.logLevel,
      browser: this.config.browser,
      printQRInTerminal: false, // Managed manually below
    });

    this.socket = socket;
    registerGatewaySocket(this.connectionId, socket);

    socket.ev.on("creds.update", saveCreds);

    socket.ev.on("connection.update", async (update) => {
      const { connection, lastDisconnect, qr } = update;

      if (qr) {
        if (this.config.printQRInTerminal !== false) {
          qrcode.generate(qr, { small: true });
        }
        let asciiQr: string | undefined;
        qrcode.generate(qr, { small: true }, (rendered) => {
          asciiQr = rendered;
        });
        this.callbacks.onQR?.(qr, asciiQr);
      }

      if (connection === "open") {
        this.reconnectAttempts = 0;
        const userJid = socket.user?.id || socket.user?.jid || "unknown";
        this.callbacks.onConnected?.(userJid);
      } else if (connection === "close") {
        unregisterGatewaySocket(this.connectionId);
        const error = lastDisconnect?.error;
        const statusCode = (error as Boom)?.output?.statusCode;
        const isLoggedOut = statusCode === DisconnectReason.loggedOut;

        // Requirement: 515 Stream Error Handling
        if (statusCode === POST_PAIRING_RESTART_STATUS || statusCode === DisconnectReason.restartRequired) {
          console.info("[WhatsApp Controller] Caught post-pairing 515 Stream Error / restartRequired. Silently reconnecting with saved credentials...");
          setTimeout(() => {
            if (!this.isExplicitStop) {
              this.start().catch((err) => this.callbacks.onError?.(err));
            }
          }, 1000);
          return;
        }

        if (isLoggedOut) {
          console.warn("[WhatsApp Controller] Session logged out. Clearing auth credentials...");
          await clearAuthSession(authDir);
          this.callbacks.onDisconnected?.({ statusCode, isLoggedOut: true, errorText: "Logged out" });
          return;
        }

        this.callbacks.onDisconnected?.({ statusCode, isLoggedOut: false, errorText: String(error || "Connection closed") });

        if (!this.isExplicitStop) {
          this.reconnectAttempts++;
          const delayMs = Math.min(1000 * Math.pow(2, this.reconnectAttempts), 30_000);
          console.info(`[WhatsApp Controller] Reconnecting in ${delayMs}ms (attempt #${this.reconnectAttempts})...`);
          setTimeout(() => {
            if (!this.isExplicitStop) {
              this.start().catch((err) => this.callbacks.onError?.(err));
            }
          }, delayMs);
        }
      }
    });
  }

  public async stop(): Promise<void> {
    this.isExplicitStop = true;
    if (this.socket) {
      unregisterGatewaySocket(this.connectionId);
      try {
        this.socket.end(undefined);
      } catch {
        // ignore close errors
      }
      this.socket = null;
    }
  }
}
