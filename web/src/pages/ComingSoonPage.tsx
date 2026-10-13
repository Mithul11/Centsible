export function ComingSoonPage({ title, description }: { title: string; description: string }) {
  return (
    <section aria-labelledby="coming-soon-title">
      <h1 id="coming-soon-title">
        {title} <span className="badge-soon badge-soon-large">Coming soon</span>
      </h1>
      <div className="card">
        <p>{description}</p>
        <p className="muted">This screen is not built yet. It will use numbers computed by the Centsible API only.</p>
      </div>
    </section>
  );
}
