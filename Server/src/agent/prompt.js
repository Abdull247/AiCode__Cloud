/** Build the system prompt for one run: config prompt + workspace facts. */
export function buildSystemPrompt(base, { mode, currentFile, selectedCode, language, projectRoot }) {
  const lines = [base.trim()];

  lines.push('');
  lines.push(`Mode: ${mode || 'BUILD'}.`);
  lines.push(`Workspace root on this server: ${projectRoot || '/'}.`);

  if (language) lines.push(`Project language: ${language}.`);
  if (currentFile) lines.push(`File the user looks at: ${currentFile}.`);
  if (selectedCode) {
    lines.push('');
    lines.push('Selected code:');
    lines.push('```');
    lines.push(String(selectedCode).slice(0, 4000));
    lines.push('```');
  }

  lines.push('');
  lines.push('Tool paths are relative to the workspace root. Commands run with bash on this server.');

  return lines.join('\n');
}
