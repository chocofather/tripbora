import Script from 'next/script';
import { randomTravelView } from '../../lib/view';

export default async function RandomTravelPage() {
  const v = await randomTravelView();
  return <>
    <div id="random-travel-i18n" hidden {...v.messages} />
    <section className="random-travel-page" aria-labelledby="random-travel-title">
      <div className="random-travel-shell">
        <header className="random-travel-hero">
          <div className="random-travel-copy">
            <span className="random-travel-eyebrow">{v.eyebrow}</span>
            <h1 id="random-travel-title">{v.heading}</h1>
            <p className="random-travel-subtitle">{v.subtitle}</p>
            <div id="random-scope-group" className="random-scope-group" role="group" aria-label={v.scopeLabel}>
              <button type="button" className="random-scope-button is-active" data-random-scope="domestic" aria-pressed="true">{v.domestic}</button>
              <button type="button" className="random-scope-button" data-random-scope="overseas" aria-pressed="false">{v.overseas}</button>
            </div>
            <button type="button" id="random-draw-button" className="random-draw-button">
              <span aria-hidden="true">✈</span>{' '}<span>{v.messages['data-draw-button']}</span>
            </button>
          </div>
          <div className="random-travel-decoration" aria-hidden="true"><img src={v.image} alt="" /></div>
        </header>
        <p id="random-status" className="random-status" aria-live="polite" />
        <div id="random-stage" className="random-stage" hidden aria-hidden="true">
          <span id="random-stage-label">{v.messages['data-phase-selecting']}</span><strong id="random-stage-name" />
        </div>
        <section id="random-result" className="random-result" aria-live="polite" hidden />
      </div>
    </section>
    <Script src={v.script} strategy="afterInteractive" />
  </>;
}
