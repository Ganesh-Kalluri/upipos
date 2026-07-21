import makeWASocket, {
  fetchLatestBaileysVersion,
  type AuthenticationState,
  type SocketConfig,
  type WASocket,
} from "@whiskeysockets/baileys";
import pino from "pino";

export interface CreateSocketOptions {
  authState: AuthenticationState;
  logLevel?: "trace" | "debug" | "info" | "warn" | "error" | "silent";
  browser?: [string, string, string];
  printQRInTerminal?: boolean;
}

export async function createWhatsAppSocket(options: CreateSocketOptions): Promise<WASocket> {
  const logger = pino({ level: options.logLevel ?? "silent" });
  let version: [number, number, number] | undefined;

  try {
    const fetched = await fetchLatestBaileysVersion();
    version = fetched.version;
  } catch {
    version = [2, 3000, 1015901307];
  }

  const socketConfig: Partial<SocketConfig> = {
    version,
    auth: options.authState,
    logger: logger as any,
    printQRInTerminal: options.printQRInTerminal ?? false,
    browser: options.browser ?? ["LocalWhatsAppGateway", "Chrome", "120.0.0.0"],
    generateHighQualityLinkPreview: true,
    syncFullHistory: false,
    markOnlineOnConnect: true,
    connectTimeoutMs: 60_000,
    keepAliveIntervalMs: 30_000,
    retryRequestOptions: {
      maxRetries: 5,
      delayMs: 250,
    },
  };

  return makeWASocket(socketConfig);
}
