# Publishing the Action to GitHub Marketplace

Marketplace publication is a manual step in the GitHub UI. No workflow in this repository publishes the listing, and `action.yml` alone does not create it. Do it only after the release checks in [RELEASE-CANDIDATE.md](RELEASE-CANDIDATE.md) pass.

## Requirements

GitHub lists an action without review when:

- the repository is public;
- the repository root has exactly one action metadata file (`action.yml`);
- the `name` in `action.yml` (`AIV Integrity Gate`) is unique on Marketplace and does not match a GitHub user, organization or category;
- the repository owner has accepted the GitHub Marketplace Developer Agreement;
- the person publishing uses two-factor authentication.

See GitHub's [Publishing actions in GitHub Marketplace](https://docs.github.com/en/actions/how-tos/create-and-publish-actions/publish-in-github-marketplace).

## What the listing shows

| Listing field | Source |
|---|---|
| Title | `name` in `action.yml` at the published tag |
| Short description | `description` in `action.yml` at the published tag |
| Icon and color | `branding` in `action.yml` |
| Page body | `README.md` at the published tag |
| Version | the release tag, for example `v3.0.4` |
| Categories | chosen in the release form |

The title, description and page body are read from the tagged commit. Changing them needs a new release; editing `main` does not update an existing listing.

## Publish a release to Marketplace

1. Open **Releases** and edit the verified release (for example `v3.0.4`), or draft a release for a new tag.
2. Under **Release Action**, select **Publish this Action to the GitHub Marketplace**. If the box is disabled, the repository owner must first accept the Marketplace Developer Agreement from the link shown there.
3. Fix any metadata errors the form reports until it shows **Everything looks good!**
4. Choose the categories: primary **Code quality**, secondary **Continuous integration**.
5. Keep the existing tag and title. Do not move or recreate a published tag.
6. Click **Update release** (or **Publish release**).

Each later release must be published to Marketplace the same way, or the listing stays on the older version.

## Listing wording

Describe what AIV checks, not who wrote the change:

- Deterministic pull-request integrity checks with JSON and SARIF evidence.
- Shadow mode for adoption before anything blocks.
- Policy read from the protected base commit.
- Every report states what was not checked.

Do not describe AIV as an AI-authorship or "AI slop" detector, and do not claim it replaces secret scanners, SAST tools or code review. Do not quote savings or percentages that are not measured and published in this repository.

In the workflow examples on the page body, pin the Action to the full release commit SHA, as in [GITHUB-QUICKSTART.md](GITHUB-QUICKSTART.md).

## Remove a listing

Edit each release published to Marketplace, clear **Publish this Action to the GitHub Marketplace**, and click **Update release**. Removing the listing does not delete releases, tags or Maven Central artifacts, and pinned workflows keep working.
