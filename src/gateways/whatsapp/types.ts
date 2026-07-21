import type { WASocket, proto, WAMessageKey } from "@whiskeysockets/baileys";

export interface WhatsAppGatewayConfig {
  /** Directory path to store session authentication tokens (default: ./.local-session/whatsapp/default) */
  authDir?: string;
  /** Print QR code to terminal output (default: true) */
  printQRInTerminal?: boolean;
  /** Custom pino logger level ('trace' | 'debug' | 'info' | 'warn' | 'error' | 'silent') */
  logLevel?: "trace" | "debug" | "info" | "warn" | "error" | "silent";
  /** Optional custom browser name tuple e.g. ['MyLocalApp', 'Chrome', '1.0.0'] */
  browser?: [string, string, string];
  /** Self phone number or JID for self-chat loop filtering */
  selfPhoneOrJid?: string;
}

export interface InboundMediaAttachment {
  buffer: Buffer;
  mimetype: string;
  filename?: string;
}

export interface ParsedInboundMessage {
  id: string;
  from: string; // E164 phone or sender JID
  fromJid: string;
  fromMe: boolean;
  senderName?: string;
  timestamp: number;
  text?: string;
  media?: InboundMediaAttachment;
  rawMessage: proto.IWebMessageInfo;
}

export interface SendTextOptions {
  quoted?: proto.IWebMessageInfo;
}

export interface SendMediaOptions {
  caption?: string;
  fileName?: string;
  mimetype?: string;
  /** Deliver audio as WhatsApp PTT Voice Note (default: true for audio) */
  ptt?: boolean;
  quoted?: proto.IWebMessageInfo;
}

export interface WhatsAppGatewayEvents {
  qr: (qrCode: string, asciiQr?: string) => void;
  connected: (userJid: string) => void;
  disconnected: (reason: { statusCode?: number; isLoggedOut: boolean; errorText?: string }) => void;
  message: (message: ParsedInboundMessage) => void;
  error: (err: Error) => void;
}
