import { Observable } from 'rxjs';

export interface SseMessage {
  event: string;
  data: string;
  id?: string;
}

export class SseHttpError extends Error {
  constructor(readonly status: number) {
    super(`SSE request failed with HTTP ${status}`);
  }
}

/**
 * Incremental parser for the text/event-stream format. Network chunks can split lines or events
 * anywhere, so it buffers until an event is complete (blank line).
 */
export class SseParser {
  private buffer = '';
  private event = '';
  private data: string[] = [];
  private id: string | undefined;

  push(chunk: string): SseMessage[] {
    this.buffer += chunk;
    const lines = this.buffer.split(/\r\n|\r|\n/);
    this.buffer = lines.pop() ?? ''; // last piece may be an incomplete line
    const messages: SseMessage[] = [];

    for (const line of lines) {
      if (line === '') {
        if (this.data.length > 0) {
          messages.push({ event: this.event || 'message', data: this.data.join('\n'), id: this.id });
        }
        this.event = '';
        this.data = [];
        this.id = undefined;
      } else if (!line.startsWith(':')) { // lines starting with ':' are comments (heartbeats)
        const colon = line.indexOf(':');
        const field = colon === -1 ? line : line.slice(0, colon);
        const value = colon === -1 ? '' : line.slice(colon + 1).replace(/^ /, '');
        if (field === 'event') this.event = value;
        else if (field === 'data') this.data.push(value);
        else if (field === 'id') this.id = value;
      }
    }
    return messages;
  }
}

/**
 * Opens a Server-Sent Events stream with fetch. Unlike the native EventSource, fetch can send the
 * Authorization header, so the token never goes in the URL (where it would end up in proxy logs).
 * Unsubscribing aborts the HTTP request.
 */
export function sseStream(url: string, token: string, fetchFn: typeof fetch = fetch): Observable<SseMessage> {
  return new Observable<SseMessage>((subscriber) => {
    const controller = new AbortController();

    (async () => {
      const response = await fetchFn(url, {
        headers: { Authorization: `Bearer ${token}`, Accept: 'text/event-stream' },
        signal: controller.signal,
      });
      if (!response.ok || !response.body) {
        throw new SseHttpError(response.status);
      }
      const reader = response.body.pipeThrough(new TextDecoderStream()).getReader();
      const parser = new SseParser();
      for (;;) {
        const { value, done } = await reader.read();
        if (done) break;
        parser.push(value).forEach((message) => subscriber.next(message));
      }
      subscriber.complete(); // server closed the stream (e.g. connection timeout)
    })().catch((error: unknown) => {
      if (!controller.signal.aborted) {
        subscriber.error(error);
      }
    });

    return () => controller.abort();
  });
}
