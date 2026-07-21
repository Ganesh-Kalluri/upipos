import { EventEmitter } from "node:events";
import type { WASocket, proto } from "@whiskeysockets/baileys";
import { ConnectionController } from "./connection-controller.js";
import { registerInboundMonitor } from "./inbound/monitor.js";
import { MessageDeduplicationCache } from "./inbound/dedupe.js";
import { sendTextMessage, sendMediaMessage } from "./send.js";
import type {
  WhatsAppGatewayConfig,
  SendTextOptions,
  SendMediaOptions,
  ParsedInboundMessage,
  WhatsAppGatewayEvents,
} from "./types.js";

export declare interface LocalWhatsAppGateway {
  on<U extends keyof WhatsAppGatewayEvents>(event: U, listener: WhatsAppGatewayEvents[U]): this;
  emit<U extends keyof WhatsAppGatewayEvents>(event: U, ...args: Parameters<WhatsAppGatewayEvents[U]>): boolean;
}

export class LocalWhatsAppGateway extends EventEmitter {
  private controller: ConnectionController | null = null;
  private config: WhatsAppGatewayConfig;
  private dedupeCache: MessageDeduplicationCache;
  private unregisterMonitor: (() => void) | null = null;

  constructor(config: WhatsAppGatewayConfig = {}) {
    super();
    this.config = config;
    this.dedupeCache = new MessageDeduplicationCache();
  }

  public get socket(): WASocket | null {
    return this.controller?.activeSocket ?? null;
  }

  public async start(): Promise<void> {
    if (this.controller) {
      await this.stop();
    }

    this.controller = new ConnectionController(this.config, {
      onQR: (qr, asciiQr) => this.emit("qr", qr, asciiQr),
      onConnected: (userJid) => {
        const sock = this.socket;
        if (sock) {
          if (this.unregisterMonitor) {
            this.unregisterMonitor();
          }
          this.unregisterMonitor = registerInboundMonitor(sock, {
            dedupeCache: this.dedupeCache,
            onMessage: (msg) => this.emit("message", msg),
            onError: (err) => this.emit("error", err),
          });
        }
        this.emit("connected", userJid);
      },
      onDisconnected: (reason) => this.emit("disconnected", reason),
      onError: (err) => this.emit("error", err),
    });

    await this.controller.start();
  }

  public async stop(): Promise<void> {
    if (this.unregisterMonitor) {
      this.unregisterMonitor();
      this.unregisterMonitor = null;
    }
    if (this.controller) {
      await this.controller.stop();
      this.controller = null;
    }
  }

  public async sendText(
    to: string,
    text: string,
    options?: SendTextOptions,
  ): Promise<proto.WebMessageInfo> {
    const sock = this.socket;
    if (!sock) {
      throw new Error("WhatsApp Gateway is not connected. Call start() first.");
    }
    const result = await sendTextMessage(sock, to, text, options);
    if (result.key?.id) {
      this.dedupeCache.trackSentMessage(result.key.id);
    }
    return result;
  }

  public async sendMedia(
    to: string,
    media: { buffer: Buffer; mimetype?: string; filename?: string },
    options?: SendMediaOptions,
  ): Promise<proto.WebMessageInfo> {
    const sock = this.socket;
    if (!sock) {
      throw new Error("WhatsApp Gateway is not connected. Call start() first.");
    }
    const result = await sendMediaMessage(sock, to, media, options);
    if (result.key?.id) {
      this.dedupeCache.trackSentMessage(result.key.id);
    }
    return result;
  }
}
