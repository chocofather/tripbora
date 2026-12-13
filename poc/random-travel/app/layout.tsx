import type { Metadata } from 'next';
import type { ReactNode } from 'react';
import { randomTravelView } from '../lib/view';

export const dynamic = 'force-dynamic';

export async function generateMetadata(): Promise<Metadata> {
  const view = await randomTravelView();
  return { title: view.title, description: view.description,
    robots: { index: false, follow: false }, alternates: { canonical: view.canonical } };
}

export default async function RootLayout({ children }: { children: ReactNode }) {
  const view = await randomTravelView();
  return (
    <html lang={view.language}>
      <head>
        {view.styles.map(href => <link key={href} rel="stylesheet" href={href} />)}
        {view.social.map((meta, i) => <meta key={i} {...meta} />)}
        {view.alternateLanguages.map(link =>
          <link key={link.language} rel="alternate" hrefLang={link.language} href={link.href} />)}
        {view.structuredData.map((json, i) => <script key={i} type="application/ld+json">{json}</script>)}
      </head>
      <body className={view.bodyClass}><main><div>{children}</div></main></body>
    </html>
  );
}
