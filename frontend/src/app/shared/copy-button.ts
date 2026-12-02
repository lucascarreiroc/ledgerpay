import { Component, input, signal } from '@angular/core';

@Component({
  selector: 'app-copy-button',
  template: `
    <button type="button" class="link-button" (click)="copy()" [attr.aria-label]="label()">
      {{ copied() ? 'Copiado ✓' : label() }}
    </button>
  `,
})
export class CopyButton {
  readonly value = input.required<string>();
  readonly label = input('Copiar');
  protected readonly copied = signal(false);

  protected async copy(): Promise<void> {
    try {
      await navigator.clipboard.writeText(this.value());
      this.copied.set(true);
      setTimeout(() => this.copied.set(false), 1500);
    } catch {
      // clipboard unavailable (insecure context): ignore
    }
  }
}
