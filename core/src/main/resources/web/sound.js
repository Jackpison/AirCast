// Turns the shared sound into 20 ms blocks of 16-bit stereo.
class Tap extends AudioWorkletProcessor {
  constructor() { super(); this.block = new Int16Array(1920); this.at = 0; }
  process(inputs) {
    const left = inputs[0][0];
    if (!left) return true;
    const right = inputs[0][1] || left;
    for (let i = 0; i < left.length; i++) {
      this.block[this.at++] = Math.max(-1, Math.min(1, left[i])) * 32767;
      this.block[this.at++] = Math.max(-1, Math.min(1, right[i])) * 32767;
      if (this.at === 1920) { this.port.postMessage(this.block.buffer, [this.block.buffer]); this.block = new Int16Array(1920); this.at = 0; }
    }
    return true;
  }
}
registerProcessor("tap", Tap);
