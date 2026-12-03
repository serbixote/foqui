import type { APIRoute } from "astro";
import { getPosts } from "../lib/posts";
import { siteOrigin } from "../lib/site";

function escapeXml(value: string): string {
  return value
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

export const GET: APIRoute = async ({ site }) => {
  const origin = siteOrigin(site);
  const posts = await getPosts();
  const feedUrl = new URL("/rss.xml", origin).href;
  const items = posts
    .map((post) => {
      const link = new URL(`/blog/${post.id}`, origin).href;
      const updated = post.data.updatedDate ?? post.data.pubDate;
      return `    <item>
      <title>${escapeXml(post.data.title)}</title>
      <link>${link}</link>
      <guid isPermaLink="true">${link}</guid>
      <pubDate>${post.data.pubDate.toUTCString()}</pubDate>
      <description>${escapeXml(post.data.description)}</description>
      <atom:updated>${updated.toISOString()}</atom:updated>
    </item>`;
    })
    .join("\n");

  const xml = `<?xml version="1.0" encoding="UTF-8"?>
<rss version="2.0" xmlns:atom="http://www.w3.org/2005/Atom">
  <channel>
    <title>Foqui Blog</title>
    <link>${new URL("/blog", origin).href}</link>
    <description>Practical guides on focus, phone habits, and productivity apps.</description>
    <language>en</language>
    <lastBuildDate>${new Date().toUTCString()}</lastBuildDate>
    <atom:link href="${feedUrl}" rel="self" type="application/rss+xml"/>
${items}
  </channel>
</rss>
`;

  return new Response(xml, {
    headers: {
      "Content-Type": "application/rss+xml; charset=utf-8",
    },
  });
};
