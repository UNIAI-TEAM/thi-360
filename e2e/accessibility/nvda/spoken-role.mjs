// NVDA logs a speech sequence. Punctuation may delimit separate strings;
// intervening words (for example "dialog") are meaningful and must not be discarded.
export function namesButton(line, name) {
  if (!line.startsWith('Speaking ')) return false;
  const words = value => value.normalize('NFC').toLocaleLowerCase('vi').match(/[\p{L}\p{N}]+/gu) ?? [];
  const tokens = words(line.slice('Speaking '.length));
  const wanted = words(name);
  if (!wanted.length) return false;
  const roles = [['nút'], ['button'], ['push', 'button']];
  return roles.some(role => {
    const choices = [[...wanted, ...role], [...role, ...wanted]];
    return choices.some(seq => tokens.some((_, start) =>
      seq.every((token, at) => tokens[start + at] === token)));
  });
}
