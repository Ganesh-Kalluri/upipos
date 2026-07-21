import type { WASocket } from "@whiskeysockets/baileys";

const REGISTRY_SYMBOL = Symbol.for("my-app.whatsapp.registry");

interface GatewayRegistryStore {
  sockets: Map<string, WASocket>;
}

function getGlobalStore(): GatewayRegistryStore {
  const globalObj = globalThis as unknown as Record<symbol, GatewayRegistryStore>;
  if (!globalObj[REGISTRY_SYMBOL]) {
    globalObj[REGISTRY_SYMBOL] = {
      sockets: new Map<string, WASocket>(),
    };
  }
  return globalObj[REGISTRY_SYMBOL];
}

export function registerGatewaySocket(id: string, socket: WASocket): void {
  const store = getGlobalStore();
  store.sockets.set(id, socket);
}

export function unregisterGatewaySocket(id: string): void {
  const store = getGlobalStore();
  store.sockets.delete(id);
}

export function getGatewaySocket(id: string): WASocket | undefined {
  const store = getGlobalStore();
  return store.sockets.get(id);
}
