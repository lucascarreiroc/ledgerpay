import { firstValueFrom, toArray } from 'rxjs';
import { SseHttpError, SseParser, sseStream } from './sse';

describe('SseParser', () => {
  it('parses complete events with name, id and data', () => {
    const parser = new SseParser();
    expect(parser.push('id:1\nevent:notification\ndata:{"a":1}\n\n')).toEqual([
      { id: '1', event: 'notification', data: '{"a":1}' },
    ]);
  });

  it('handles events split across network chunks at any position', () => {
    const parser = new SseParser();
    expect(parser.push('event:notif')).toEqual([]);
    expect(parser.push('ication\nda')).toEqual([]);
    expect(parser.push('ta: hello\n')).toEqual([]);
    expect(parser.push('\n')).toEqual([{ event: 'notification', data: 'hello', id: undefined }]);
  });

  it('joins multi-line data, ignores comments and supports CRLF', () => {
    const parser = new SseParser();
    const messages = parser.push(':keep-alive\r\n\r\ndata:line 1\r\ndata:line 2\r\n\r\n');
    expect(messages).toEqual([{ event: 'message', data: 'line 1\nline 2', id: undefined }]);
  });
});

describe('sseStream', () => {
  function fakeFetch(status: number, chunks: string[]): typeof fetch {
    return (async (_url: RequestInfo | URL, init?: RequestInit) => {
      expect((init?.headers as Record<string, string>)['Authorization']).toBe('Bearer token-123');
      const body = new ReadableStream<Uint8Array>({
        start(controller) {
          chunks.forEach((c) => controller.enqueue(new TextEncoder().encode(c)));
          controller.close();
        },
      });
      return new Response(status === 200 ? body : null, { status });
    }) as typeof fetch;
  }

  it('sends the token in the Authorization header and emits parsed events', async () => {
    const stream = sseStream('/stream', 'token-123', fakeFetch(200, ['event:connected\ndata:ok\n\n', 'data:x\n\n']));
    const events = await firstValueFrom(stream.pipe(toArray()));
    expect(events.map((e) => e.event)).toEqual(['connected', 'message']);
  });

  it('fails with the HTTP status so callers can react to 401', async () => {
    const stream = sseStream('/stream', 'token-123', fakeFetch(401, []));
    await expect(firstValueFrom(stream)).rejects.toEqual(new SseHttpError(401));
  });
});
