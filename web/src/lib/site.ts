export const publisherName = "The Boring Builders";

export function publicPath(pathname: string): string {
  const path = pathname.replace(/\.html$/, "");
  return path === "" ? "/" : path;
}

export function siteOrigin(site: URL | undefined): URL {
  return site ?? new URL("https://foqui.theboringbuilders.xyz");
}

export function publisherNode(site: URL | undefined) {
  const origin = siteOrigin(site);
  return {
    "@type": "Organization",
    name: publisherName,
    url: new URL("/", origin).href,
    logo: {
      "@type": "ImageObject",
      url: new URL("/icon.png", origin).href,
    },
  };
}
