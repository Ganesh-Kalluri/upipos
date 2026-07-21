export { LocalWhatsAppGateway } from "./gateway.js";
export { startWhatsAppGatewayServer } from "./server.js";
export { markdownToWhatsApp, toWhatsappJid, jidToE164, normalizeE164 } from "./targets-runtime.js";
export { getGatewaySocket } from "./connection-controller-registry.js";
export type {
  WhatsAppGatewayConfig,
  ParsedInboundMessage,
  InboundMediaAttachment,
  SendTextOptions,
  SendMediaOptions,
  WhatsAppGatewayEvents,
} from "./types.js";
