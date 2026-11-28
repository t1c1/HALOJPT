export function speechPages(text) {
    const ascii = text.normalize("NFKD").replace(/[\u0300-\u036f]/g, "")
        .replace(/[‘’]/g, "'").replace(/[“”]/g, '"').replace(/[–—]/g, "-")
        .replace(/…/g, "...").replace(/[^\x20-\x7e\s]/g, "?");
    const lines = [];
    let line = "";
    for (let word of ascii.match(/\S+/g) || []) {
        if (line && line.length + word.length + 1 > 8) {
            lines.push(line);
            line = "";
        }
        while (word.length > 8) {
            lines.push(word.slice(0, 8));
            word = word.slice(8);
        }
        line += (line ? " " : "") + word;
    }
    if (line) lines.push(line);
    const pages = [];
    for (let i = 0; i < lines.length; i += 7) pages.push(lines.slice(i, i + 7));
    return pages;
}
