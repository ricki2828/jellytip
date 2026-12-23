import { createRequire } from "node:module";
import { rolldown } from "rolldown";

/** Bundle a src/kit .tsx (node cannot run JSX) and return its exports; the stylesheet it imports is left out. */
export async function loadKit(file: string): Promise<Record<string, any>> {
  const bundle = await rolldown({
    input: new URL(`../../src/kit/${file}`, import.meta.url).pathname,
    external: ["react", "react/jsx-runtime"],
    transform: { jsx: { runtime: "automatic" } },
    plugins: [{ name: "no-css", load: (id) => (id.endsWith(".css") ? { code: "", moduleType: "js" } : null) }],
  });
  const result = await bundle.generate({ format: "cjs" });
  await bundle.close();
  const module = { exports: {} as Record<string, any> };
  new Function("require", "module", "exports", result.output[0].code)(createRequire(import.meta.url), module, module.exports);
  return module.exports;
}
