import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { ApiError } from '../api/client';
import {
  buildShortRedirectUrl,
  createShortUrl,
  deleteClientUrl,
  fetchClientStats,
  fetchClientUrls,
} from '../api/dashboard';
import type {
  ClientDashboardStatsResponse,
  PagedResponse,
  ShortUrlResponse,
} from '../api/types';
import { useAuth } from '../auth/AuthContext';
import { AppShell } from '../components/AppShell';
import { ConfirmDeleteButton } from '../components/ConfirmDeleteButton';
import {
  copyToClipboard,
  formatDateTime,
  formatNumber,
  getErrorMessage,
  isShortUrlExpired,
  toSafeHttpUrl,
} from '../components/formatUtils';
import { PaginationControls } from '../components/PaginationControls';
import {
  validateCreateShortUrlForm,
  type CreateUrlFieldErrors,
} from '../components/urlValidation';

export function ClientDashboardPage() {
  const { authorizedRequest } = useAuth();

  const [stats, setStats] = useState<ClientDashboardStatsResponse | null>(null);
  const [statsLoading, setStatsLoading] = useState(true);
  const [statsError, setStatsError] = useState<string | null>(null);

  const [urlsPage, setUrlsPage] = useState<PagedResponse<ShortUrlResponse> | null>(null);
  const [urlsLoading, setUrlsLoading] = useState(true);
  const [urlsError, setUrlsError] = useState<string | null>(null);

  const [searchDraft, setSearchDraft] = useState('');
  const [appliedSearch, setAppliedSearch] = useState('');
  const [sort, setSort] = useState('createdAt,desc');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(10);
  const [refreshTick, setRefreshTick] = useState(0);

  const [originalUrl, setOriginalUrl] = useState('');
  const [customCode, setCustomCode] = useState('');
  const [expiresAtLocal, setExpiresAtLocal] = useState('');
  const [createErrors, setCreateErrors] = useState<CreateUrlFieldErrors>({});
  const [createBanner, setCreateBanner] = useState<string | null>(null);
  const [createdUrl, setCreatedUrl] = useState<ShortUrlResponse | null>(null);
  const [isCreating, setIsCreating] = useState(false);

  const [actionError, setActionError] = useState<string | null>(null);
  const [deletingCode, setDeletingCode] = useState<string | null>(null);
  const [copiedCode, setCopiedCode] = useState<string | null>(null);

  const triggerRefresh = useCallback(() => {
    setRefreshTick((tick) => tick + 1);
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    setStatsLoading(true);
    setStatsError(null);

    fetchClientStats(authorizedRequest, controller.signal)
      .then((data) => {
        if (!controller.signal.aborted) {
          setStats(data);
        }
      })
      .catch((error: unknown) => {
        if (controller.signal.aborted || (error instanceof DOMException && error.name === 'AbortError')) {
          return;
        }
        setStatsError(getErrorMessage(error, 'Failed to load dashboard statistics.'));
      })
      .finally(() => {
        if (!controller.signal.aborted) {
          setStatsLoading(false);
        }
      });

    return () => controller.abort();
  }, [authorizedRequest, refreshTick]);

  useEffect(() => {
    const controller = new AbortController();
    setUrlsLoading(true);
    setUrlsError(null);

    fetchClientUrls(
      authorizedRequest,
      { page, size, sort, search: appliedSearch },
      controller.signal,
    )
      .then((data) => {
        if (!controller.signal.aborted) {
          setUrlsPage(data);
        }
      })
      .catch((error: unknown) => {
        if (controller.signal.aborted || (error instanceof DOMException && error.name === 'AbortError')) {
          return;
        }
        setUrlsError(getErrorMessage(error, 'Failed to load your short links.'));
      })
      .finally(() => {
        if (!controller.signal.aborted) {
          setUrlsLoading(false);
        }
      });

    return () => controller.abort();
  }, [authorizedRequest, page, size, sort, appliedSearch, refreshTick]);

  async function handleCopy(shortCode: string) {
    const ok = await copyToClipboard(buildShortRedirectUrl(shortCode));
    if (ok) {
      setCopiedCode(shortCode);
      globalThis.setTimeout(() => {
        setCopiedCode((current) => (current === shortCode ? null : current));
      }, 2000);
    }
  }

  async function handleCreateSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (isCreating) {
      return;
    }

    const validation = validateCreateShortUrlForm({
      originalUrl,
      customCode,
      expiresAtLocal,
    });
    if (Object.keys(validation).length > 0) {
      setCreateErrors(validation);
      setCreateBanner(null);
      return;
    }

    setCreateErrors({});
    setCreateBanner(null);
    setCreatedUrl(null);
    setIsCreating(true);

    try {
      const created = await createShortUrl(authorizedRequest, {
        originalUrl,
        customCode: customCode.trim() || undefined,
        expiresAt: expiresAtLocal ? new Date(expiresAtLocal).toISOString() : undefined,
      });
      setCreatedUrl(created);
      setOriginalUrl('');
      setCustomCode('');
      setExpiresAtLocal('');
      setPage(0);
      triggerRefresh();
    } catch (error) {
      if (error instanceof ApiError) {
        const nextFieldErrors: CreateUrlFieldErrors = {};
        if (error.validationErrors.originalUrl) {
          nextFieldErrors.originalUrl = error.validationErrors.originalUrl;
        }
        if (error.validationErrors.customCode) {
          nextFieldErrors.customCode = error.validationErrors.customCode;
        }
        if (error.validationErrors.expiresAt) {
          nextFieldErrors.expiresAt = error.validationErrors.expiresAt;
        }
        setCreateErrors(nextFieldErrors);
        setCreateBanner(
          Object.keys(nextFieldErrors).length > 0 && error.status === 400
            ? 'Please correct the highlighted fields.'
            : getErrorMessage(error, 'Unable to create short URL.'),
        );
      } else {
        setCreateBanner(getErrorMessage(error, 'Unable to create short URL.'));
      }
    } finally {
      setIsCreating(false);
    }
  }

  async function handleDeleteUrl(shortCode: string) {
    setActionError(null);
    setDeletingCode(shortCode);
    try {
      await deleteClientUrl(authorizedRequest, shortCode);
      if (urlsPage && urlsPage.content.length === 1 && page > 0) {
        setPage(page - 1);
      } else {
        triggerRefresh();
      }
    } catch (error) {
      setActionError(getErrorMessage(error, `Failed to delete short URL '${shortCode}'.`));
    } finally {
      setDeletingCode(null);
    }
  }

  function handleSearchSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setPage(0);
    setAppliedSearch(searchDraft.trim());
  }

  function handleClearSearch() {
    setSearchDraft('');
    setAppliedSearch('');
    setPage(0);
  }

  const hasLinks = (stats?.totalLinks ?? 0) > 0;

  return (
    <AppShell
      title="Client Dashboard"
      subtitle="Create short links and track how often people open them."
    >
      <section className="client-top-grid" aria-label="Create link and overview">
        <article aria-labelledby="create-link-heading" className="workbench-card card-focal">
          <div className="section-header">
            <div>
              <h2 id="create-link-heading">Create short link</h2>
              <p className="section-description">
                Shorten an HTTP or HTTPS destination URL with an optional custom code and expiration.
              </p>
            </div>
          </div>

          {createBanner && (
            <div className="alert-error" role="alert" aria-live="assertive">
              {createBanner}
            </div>
          )}

          {createdUrl && (
            <div className="alert-success alert-with-action" role="status" aria-live="polite">
              <div>
                <strong>Created:</strong>{' '}
                <span className="mono-code">{createdUrl.shortCode}</span>{' '}
                <span className="muted-inline">({buildShortRedirectUrl(createdUrl.shortCode)})</span>
              </div>
              <button
                type="button"
                className="btn-secondary btn-sm"
                onClick={() => {
                  void handleCopy(createdUrl.shortCode);
                }}
              >
                {copiedCode === createdUrl.shortCode ? 'Copied' : 'Copy link'}
              </button>
            </div>
          )}

          <form onSubmit={handleCreateSubmit} noValidate className="create-link-form">
            <div className="field-group field-span-wide">
              <label htmlFor="create-original-url">Destination URL</label>
              <input
                id="create-original-url"
                name="originalUrl"
                type="url"
                placeholder="https://example.com/articles/getting-started"
                value={originalUrl}
                onChange={(e) => {
                  setOriginalUrl(e.target.value);
                  if (createErrors.originalUrl) {
                    setCreateErrors((prev) => ({ ...prev, originalUrl: undefined }));
                  }
                }}
                aria-invalid={Boolean(createErrors.originalUrl)}
                aria-describedby={createErrors.originalUrl ? 'create-url-error' : undefined}
                disabled={isCreating}
                required
              />
              {createErrors.originalUrl && (
                <p id="create-url-error" className="field-error" role="alert">
                  {createErrors.originalUrl}
                </p>
              )}
            </div>

            <div className="field-group">
              <label htmlFor="create-custom-code">Custom code (optional)</label>
              <input
                id="create-custom-code"
                name="customCode"
                type="text"
                maxLength={16}
                placeholder="launch-2026"
                value={customCode}
                onChange={(e) => {
                  setCustomCode(e.target.value);
                  if (createErrors.customCode) {
                    setCreateErrors((prev) => ({ ...prev, customCode: undefined }));
                  }
                }}
                aria-invalid={Boolean(createErrors.customCode)}
                aria-describedby={createErrors.customCode ? 'create-code-error' : 'create-code-hint'}
                disabled={isCreating}
              />
              <p id="create-code-hint" className="field-hint">
                Up to 16 letters, numbers, dashes, or underscores.
              </p>
              {createErrors.customCode && (
                <p id="create-code-error" className="field-error" role="alert">
                  {createErrors.customCode}
                </p>
              )}
            </div>

            <div className="field-group">
              <label htmlFor="create-expires-at">Expiration (optional)</label>
              <input
                id="create-expires-at"
                name="expiresAt"
                type="datetime-local"
                value={expiresAtLocal}
                onChange={(e) => {
                  setExpiresAtLocal(e.target.value);
                  if (createErrors.expiresAt) {
                    setCreateErrors((prev) => ({ ...prev, expiresAt: undefined }));
                  }
                }}
                aria-invalid={Boolean(createErrors.expiresAt)}
                aria-describedby={createErrors.expiresAt ? 'create-expires-error' : undefined}
                disabled={isCreating}
              />
              {createErrors.expiresAt && (
                <p id="create-expires-error" className="field-error" role="alert">
                  {createErrors.expiresAt}
                </p>
              )}
            </div>

            <div className="form-submit-cell field-span-wide">
              <button type="submit" className="btn-primary" disabled={isCreating}>
                {isCreating ? 'Creating...' : 'Create short link'}
              </button>
            </div>
          </form>
        </article>

        <aside aria-labelledby="client-metrics-heading" className="workbench-card account-ledger-card">
          <div className="section-header">
            <h2 id="client-metrics-heading">Link summary</h2>
            <button
              type="button"
              className="btn-secondary btn-sm"
              onClick={triggerRefresh}
              disabled={statsLoading || urlsLoading}
            >
              Refresh
            </button>
          </div>

          {statsError ? (
            <div className="alert-error alert-with-action" role="alert">
              <span>{statsError}</span>
              <button type="button" className="btn-secondary btn-sm" onClick={triggerRefresh}>
                Retry
              </button>
            </div>
          ) : statsLoading && !stats ? (
            <div className="state-box" role="status" aria-live="polite">
              Loading client statistics...
            </div>
          ) : (
            <dl className="ledger-grid">
              <div className="ledger-cell">
                <dt className="metric-label">Total links</dt>
                <dd className="metric-value">{formatNumber(stats?.totalLinks)}</dd>
              </div>
              <div className="ledger-cell">
                <dt className="metric-label">Total clicks</dt>
                <dd className="metric-value">{formatNumber(stats?.totalClicks)}</dd>
              </div>
              <div className="ledger-cell">
                <dt className="metric-label">Active links</dt>
                <dd className="metric-value">{formatNumber(stats?.activeLinks)}</dd>
              </div>
              <div className="ledger-cell">
                <dt className="metric-label">Expired links</dt>
                <dd className="metric-value">{formatNumber(stats?.expiredLinks)}</dd>
              </div>
            </dl>
          )}
        </aside>
      </section>

      {hasLinks && stats && (
        <section className="highlights-grid" aria-label="Link highlights">
          <article className="workbench-card">
            <h2>Top performing links</h2>
            {stats.topLinks.length === 0 ? (
              <p className="empty-inline">No click data recorded yet.</p>
            ) : (
              <ul className="compact-list">
                {stats.topLinks.map((link) => (
                  <li key={`top-${link.shortCode}`} className="compact-list-item">
                    <div className="compact-item-main">
                      <span className="mono-code">{link.shortCode}</span>
                      <span className="url-truncate" title={link.originalUrl}>
                        {link.originalUrl}
                      </span>
                    </div>
                    <div className="compact-item-meta">
                      <span className="stat-pill">{formatNumber(link.clickCount)} clicks</span>
                    </div>
                  </li>
                ))}
              </ul>
            )}
          </article>

          <article className="workbench-card">
            <h2>Recently created</h2>
            {stats.recentLinks.length === 0 ? (
              <p className="empty-inline">No recent links yet.</p>
            ) : (
              <ul className="compact-list">
                {stats.recentLinks.map((link) => (
                  <li key={`recent-${link.shortCode}`} className="compact-list-item">
                    <div className="compact-item-main">
                      <span className="mono-code">{link.shortCode}</span>
                      <span className="url-truncate" title={link.originalUrl}>
                        {link.originalUrl}
                      </span>
                    </div>
                    <div className="compact-item-meta">
                      <span className="muted-inline">{formatDateTime(link.createdAt)}</span>
                    </div>
                  </li>
                ))}
              </ul>
            )}
          </article>
        </section>
      )}

      <section aria-labelledby="my-links-heading" className="workbench-card">
        <div className="section-header">
          <div>
            <h2 id="my-links-heading">My short links</h2>
            <p className="section-description">
              Search, sort, copy, or remove your shortened links. Click counts sync periodically after redirects.
            </p>
          </div>
        </div>

        <div className="toolbar-row">
          <form onSubmit={handleSearchSubmit} className="search-form" role="search">
            <label htmlFor="client-url-search" className="sr-only">
              Search short links
            </label>
            <input
              id="client-url-search"
              type="search"
              placeholder="Search by code or destination URL"
              value={searchDraft}
              onChange={(e) => setSearchDraft(e.target.value)}
            />
            <button type="submit" className="btn-secondary btn-sm">
              Search
            </button>
            {(appliedSearch || searchDraft) && (
              <button
                type="button"
                className="btn-secondary btn-sm"
                onClick={handleClearSearch}
              >
                Clear
              </button>
            )}
          </form>

          <label className="inline-select">
            <span>Sort</span>
            <select
              value={sort}
              onChange={(e) => {
                setSort(e.target.value);
                setPage(0);
              }}
              aria-label="Sort short links"
            >
              <option value="createdAt,desc">Newest first</option>
              <option value="createdAt,asc">Oldest first</option>
              <option value="clickCount,desc">Most clicks</option>
              <option value="clickCount,asc">Fewest clicks</option>
              <option value="expiresAt,asc">Expiring soon</option>
              <option value="shortCode,asc">Code A to Z</option>
            </select>
          </label>
        </div>

        {actionError && (
          <div className="alert-error" role="alert">
            {actionError}
          </div>
        )}

        {urlsError ? (
          <div className="alert-error alert-with-action" role="alert">
            <span>{urlsError}</span>
            <button type="button" className="btn-secondary btn-sm" onClick={triggerRefresh}>
              Retry
            </button>
          </div>
        ) : urlsLoading && !urlsPage ? (
          <div className="state-box" role="status" aria-live="polite">
            Loading short links...
          </div>
        ) : !urlsPage || urlsPage.content.length === 0 ? (
          <div className="state-box state-box-row">
            <span>
              {appliedSearch
                ? `No short links matched "${appliedSearch}".`
                : 'No short links yet. Use the form above to create your first link.'}
            </span>
            {appliedSearch && (
              <button type="button" className="btn-secondary btn-sm" onClick={handleClearSearch}>
                Clear search
              </button>
            )}
          </div>
        ) : (
          <>
            <div className="data-table-wrap">
              <table className="data-table">
                <thead>
                  <tr>
                    <th>Short code</th>
                    <th>Destination URL</th>
                    <th>Clicks</th>
                    <th>Status</th>
                    <th>Created</th>
                    <th>Expires</th>
                    <th>Actions</th>
                  </tr>
                </thead>
                <tbody>
                  {urlsPage.content.map((item) => {
                    const expired = isShortUrlExpired(item.expiresAt);
                    const safeHref = toSafeHttpUrl(item.originalUrl);
                    return (
                      <tr key={item.shortCode}>
                        <td data-label="Short code">
                          <div className="code-cell">
                            <span className="mono-code">{item.shortCode}</span>
                            <button
                              type="button"
                              className="btn-secondary btn-xs"
                              onClick={() => {
                                void handleCopy(item.shortCode);
                              }}
                            >
                              {copiedCode === item.shortCode ? 'Copied' : 'Copy'}
                            </button>
                          </div>
                        </td>
                        <td data-label="Destination URL">
                          {safeHref ? (
                            <a
                              href={safeHref}
                              target="_blank"
                              rel="noopener noreferrer"
                              className="external-link url-truncate"
                              title={item.originalUrl}
                            >
                              {item.originalUrl}
                            </a>
                          ) : (
                            <span className="url-truncate" title={item.originalUrl}>
                              {item.originalUrl}
                            </span>
                          )}
                        </td>
                        <td data-label="Clicks">{formatNumber(item.clickCount)}</td>
                        <td data-label="Status">
                          <span className={expired ? 'status-pill status-expired' : 'status-pill status-active'}>
                            {expired ? 'Expired' : 'Active'}
                          </span>
                        </td>
                        <td data-label="Created">{formatDateTime(item.createdAt)}</td>
                        <td data-label="Expires">{formatDateTime(item.expiresAt)}</td>
                        <td data-label="Actions">
                          <ConfirmDeleteButton
                            itemName={item.shortCode}
                            isDeleting={deletingCode === item.shortCode}
                            onConfirm={() => handleDeleteUrl(item.shortCode)}
                          />
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>

            <PaginationControls
              page={urlsPage.page}
              totalPages={urlsPage.totalPages}
              totalElements={urlsPage.totalElements}
              hasPrevious={urlsPage.hasPrevious}
              hasNext={urlsPage.hasNext}
              size={size}
              disabled={urlsLoading}
              onPageChange={setPage}
              onSizeChange={(nextSize) => {
                setSize(nextSize);
                setPage(0);
              }}
            />
          </>
        )}
      </section>
    </AppShell>
  );
}
