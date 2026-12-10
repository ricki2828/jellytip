// The words on a Play button: Resume once something is part-watched, naming the episode when it is one.
export function playWord(resume: boolean, season?: number | null, episode?: number | null): string {
  if (!resume) return "Play";
  return season != null && episode != null ? `Resume S${season} E${episode}` : "Resume";
}
