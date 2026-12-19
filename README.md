# Grain Starter

Grain Starter is a template for building event-sourced Clojure web applications with Grain and Polylith. It includes self-serve Stytch authentication (Google OAuth and 6-digit email OTP) with a credential-free local development mode and self-serve account deletion.

Grain Starter includes an extensible WebMCP adapter. It supports opening and closing opted-in Starbase dialogs out of the box, and developers can add tools for other controls and actions.

## Guides

- [Run locally and try self-serve sign-in](docs/local-development.md)
- [Configure the application and Stytch production sign-in](docs/configuration.md)
- [Deploy to Fly.io (EU) behind Cloudflare Free](docs/deployment.md)
- [Set up and run the tests](docs/testing.md)
- [Curate and publish the Polish lemma catalogue](docs/lemma-catalogue-curation.md)

## License & Corpus Attribution

Grain Starter is available under the [MIT License](LICENSE). Bundled third-party components carry their own license notices.

Polish lemma frequency rankings and cumulative corpus coverage figures are derived from **KWJP100** ([Korpus Współczesnego Języka Polskiego](https://kwjp.pl), 2011–2020, Institute of Computer Science, Polish Academy of Sciences / IPI PAN, via [`ipipan/kwjp100-varia`](https://github.com/ipipan/kwjp100-varia)), used under [CC-BY 4.0](https://creativecommons.org/licenses/by/4.0/).
