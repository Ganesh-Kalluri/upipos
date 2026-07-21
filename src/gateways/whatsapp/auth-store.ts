import fs from "node:fs/promises";
import fsSync from "node:fs";
import path from "node:path";
import { useMultiFileAuthState, type AuthenticationState } from "@whiskeysockets/baileys";

export function resolveAuthDir(customDir?: string): string {
  const baseDir = process.env.HOME || process.cwd();
  if (!customDir) {
    return path.join(baseDir, ".local-session", "whatsapp", "default");
  }
  return path.isAbsolute(customDir) ? customDir : path.join(baseDir, customDir);
}

export function resolveCredsPath(authDir: string): string {
  return path.join(authDir, "creds.json");
}

export function hasValidCredsSync(authDir: string): boolean {
  const credsPath = resolveCredsPath(authDir);
  try {
    if (!fsSync.existsSync(credsPath)) return false;
    const stat = fsSync.statSync(credsPath);
    if (!stat.isFile() || stat.size === 0) return false;
    const raw = fsSync.readFileSync(credsPath, "utf8");
    JSON.parse(raw);
    return true;
  } catch {
    return false;
  }
}

export async function clearAuthSession(authDir: string): Promise<void> {
  try {
    await fs.rm(authDir, { recursive: true, force: true });
  } catch (err) {
    console.warn(`[WhatsApp AuthStore] Failed to clear auth directory ${authDir}:`, err);
  }
}

export async function initLocalAuthState(authDir: string): Promise<{
  state: AuthenticationState;
  saveCreds: () => Promise<void>;
}> {
  const resolvedDir = resolveAuthDir(authDir);
  await fs.mkdir(resolvedDir, { recursive: true });
  return await useMultiFileAuthState(resolvedDir);
}
