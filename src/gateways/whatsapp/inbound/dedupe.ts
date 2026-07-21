export class MessageDeduplicationCache {
  private seenIds: Map<string, number> = new Map();
  private readonly ttlMs: number;

  constructor(ttlMs: number = 300_000) { // 5 minutes default
    this.ttlMs = ttlMs;
  }

  public trackSentMessage(id: string): void {
    if (!id) return;
    this.cleanExpired();
    this.seenIds.set(id, Date.now());
  }

  public isDuplicateOrSelfEcho(id: string, fromMe: boolean): boolean {
    if (!id) return false;
    this.cleanExpired();
    if (this.seenIds.has(id)) {
      return true;
    }
    if (fromMe) {
      this.seenIds.set(id, Date.now());
      return true;
    }
    return false;
  }

  private cleanExpired(): void {
    const now = Date.now();
    for (const [id, timestamp] of this.seenIds.entries()) {
      if (now - timestamp > this.ttlMs) {
        this.seenIds.delete(id);
      }
    }
  }
}
