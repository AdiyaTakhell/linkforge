import { useCallback, useEffect, useRef, useState, type FormEvent, type KeyboardEvent } from 'react';
import {
  buildShortRedirectUrl,
  deleteAdminUrl,
  deleteAdminUser,
  fetchAdminStats,
  fetchAdminUrls,
  fetchAdminUsers,
  updateAdminUserRole,
} from '../api/dashboard';
import type {
  AdminDashboardStatsResponse,
  AdminShortUrlResponse,
  PagedResponse,
  Role,
  UserSummaryResponse,
} from '../api/types';
import { useAuth } from '../auth/AuthContext';
import { AppShell } from '../components/AppShell';
import { ConfirmDeleteButton } from '../components/ConfirmDeleteButton';
import {
  copyToClipboard,
  formatDateTime,
  formatNumber,
  getErrorMessage,
  toSafeHttpUrl,
} from '../components/formatUtils';
import { PaginationControls } from '../components/PaginationControls';

type AdminTab = 'urls' | 'users' | 'highlights';
const ADMIN_TABS: readonly AdminTab[] = ['urls', 'users', 'highlights'];

export function AdminDashboardPage() {
  const { authorizedRequest, user: currentUser } = useAuth();

  const [activeTab, setActiveTab] = useState<AdminTab>('urls');
  const tabRefs = useRef<Partial<Record<AdminTab, HTMLButtonElement | null>>>({});
  const [statsRefreshTick, setStatsRefreshTick] = useState(0);
  const [urlsRefreshTick, setUrlsRefreshTick] = useState(0);
  const [usersRefreshTick, setUsersRefreshTick] = useState(0);

  const [stats, setStats] = useState<AdminDashboardStatsResponse | null>(null);
  const [statsLoading, setStatsLoading] = useState(true);
  const [statsError, setStatsError] = useState<string | null>(null);

  const [urlsPage, setUrlsPage] = useState<PagedResponse<AdminShortUrlResponse> | null>(null);
  const [urlsLoading, setUrlsLoading] = useState(true);
  const [urlsError, setUrlsError] = useState<string | null>(null);
  const [urlSearchDraft, setUrlSearchDraft] = useState('');
  const [appliedUrlSearch, setAppliedUrlSearch] = useState('');
  const [userIdDraft, setUserIdDraft] = useState('');
  const [appliedUserId, setAppliedUserId] = useState<number | undefined>(undefined);
  const [urlSort, setUrlSort] = useState('createdAt,desc');
  const [urlPageNum, setUrlPageNum] = useState(0);
  const [urlPageSize, setUrlPageSize] = useState(10);
  const [urlActionMessage, setUrlActionMessage] = useState<string | null>(null);
  const [urlActionError, setUrlActionError] = useState<string | null>(null);
  const [deletingShortCode, setDeletingShortCode] = useState<string | null>(null);
  const [copiedCode, setCopiedCode] = useState<string | null>(null);

  const [usersPage, setUsersPage] = useState<PagedResponse<UserSummaryResponse> | null>(null);
  const [usersLoading, setUsersLoading] = useState(false);
  const [usersError, setUsersError] = useState<string | null>(null);
  const [userSearchDraft, setUserSearchDraft] = useState('');
  const [appliedUserSearch, setAppliedUserSearch] = useState('');
  const [userSort, setUserSort] = useState('createdAt,desc');
  const [userPageNum, setUserPageNum] = useState(0);
  const [userPageSize, setUserPageSize] = useState(10);
  const [userActionMessage, setUserActionMessage] = useState<string | null>(null);
  const [userActionError, setUserActionError] = useState<string | null>(null);
  const [updatingUserId, setUpdatingUserId] = useState<number | null>(null);
  const [deletingUserId, setDeletingUserId] = useState<number | null>(null);

  const lastUrlsFetchKeyRef = useRef<{ requestFn: typeof authorizedRequest; query: string } | null>(
    null,
  );
  const lastUsersFetchKeyRef = useRef<{ requestFn: typeof authorizedRequest; query: string } | null>(
    null,
  );

  const triggerRefresh = useCallback(() => {
    setStatsRefreshTick((tick) => tick + 1);
    setUrlsRefreshTick((tick) => tick + 1);
    setUsersRefreshTick((tick) => tick + 1);
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    setStatsLoading(true);
    setStatsError(null);

    fetchAdminStats(authorizedRequest, controller.signal)
      .then((data) => {
        if (!controller.signal.aborted) {
          setStats(data);
        }
      })
      .catch((error: unknown) => {
        if (controller.signal.aborted || (error instanceof DOMException && error.name === 'AbortError')) {
          return;
        }
        setStatsError(getErrorMessage(error, 'Failed to load system statistics.'));
      })
      .finally(() => {
        if (!controller.signal.aborted) {
          setStatsLoading(false);
        }
      });

    return () => controller.abort();
  }, [authorizedRequest, statsRefreshTick]);

  useEffect(() => {
    if (activeTab !== 'urls') {
      return;
    }
    const queryKey = JSON.stringify([
      urlPageNum,
      urlPageSize,
      urlSort,
      appliedUrlSearch,
      appliedUserId ?? null,
      urlsRefreshTick,
    ]);
    if (
      lastUrlsFetchKeyRef.current?.requestFn === authorizedRequest &&
      lastUrlsFetchKeyRef.current.query === queryKey
    ) {
      return;
    }

    const controller = new AbortController();
    setUrlsLoading(true);
    setUrlsError(null);

    fetchAdminUrls(
      authorizedRequest,
      {
        page: urlPageNum,
        size: urlPageSize,
        sort: urlSort,
        search: appliedUrlSearch,
        userId: appliedUserId,
      },
      controller.signal,
    )
      .then((data) => {
        if (!controller.signal.aborted) {
          lastUrlsFetchKeyRef.current = { requestFn: authorizedRequest, query: queryKey };
          setUrlsPage(data);
        }
      })
      .catch((error: unknown) => {
        if (controller.signal.aborted || (error instanceof DOMException && error.name === 'AbortError')) {
          return;
        }
        setUrlsError(getErrorMessage(error, 'Failed to load system URLs.'));
      })
      .finally(() => {
        if (!controller.signal.aborted) {
          setUrlsLoading(false);
        }
      });

    return () => controller.abort();
  }, [
    activeTab,
    authorizedRequest,
    urlPageNum,
    urlPageSize,
    urlSort,
    appliedUrlSearch,
    appliedUserId,
    urlsRefreshTick,
  ]);

  useEffect(() => {
    if (activeTab !== 'users') {
      return;
    }
    const queryKey = JSON.stringify([
      userPageNum,
      userPageSize,
      userSort,
      appliedUserSearch,
      usersRefreshTick,
    ]);
    if (
      lastUsersFetchKeyRef.current?.requestFn === authorizedRequest &&
      lastUsersFetchKeyRef.current.query === queryKey
    ) {
      return;
    }

    const controller = new AbortController();
    setUsersLoading(true);
    setUsersError(null);

    fetchAdminUsers(
      authorizedRequest,
      {
        page: userPageNum,
        size: userPageSize,
        sort: userSort,
        search: appliedUserSearch,
      },
      controller.signal,
    )
      .then((data) => {
        if (!controller.signal.aborted) {
          lastUsersFetchKeyRef.current = { requestFn: authorizedRequest, query: queryKey };
          setUsersPage(data);
        }
      })
      .catch((error: unknown) => {
        if (controller.signal.aborted || (error instanceof DOMException && error.name === 'AbortError')) {
          return;
        }
        setUsersError(getErrorMessage(error, 'Failed to load user accounts.'));
      })
      .finally(() => {
        if (!controller.signal.aborted) {
          setUsersLoading(false);
        }
      });

    return () => controller.abort();
  }, [activeTab, authorizedRequest, userPageNum, userPageSize, userSort, appliedUserSearch, usersRefreshTick]);

  async function handleCopy(shortCode: string) {
    const ok = await copyToClipboard(buildShortRedirectUrl(shortCode));
    if (ok) {
      setCopiedCode(shortCode);
      globalThis.setTimeout(() => {
        setCopiedCode((current) => (current === shortCode ? null : current));
      }, 2000);
    }
  }

  function handleUrlFilterSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setUrlActionError(null);
    const trimmedId = userIdDraft.trim();
    if (trimmedId && (!/^\d+$/.test(trimmedId) || Number(trimmedId) <= 0)) {
      setUrlActionError('User ID filter must be a positive integer.');
      return;
    }
    setUrlPageNum(0);
    setAppliedUrlSearch(urlSearchDraft.trim());
    setAppliedUserId(trimmedId ? Number(trimmedId) : undefined);
  }

  function handleClearUrlFilters() {
    setUrlSearchDraft('');
    setAppliedUrlSearch('');
    setUserIdDraft('');
    setAppliedUserId(undefined);
    setUrlActionError(null);
    setUrlPageNum(0);
  }

  async function handleDeleteAdminUrl(shortCode: string) {
    setUrlActionError(null);
    setUrlActionMessage(null);
    setDeletingShortCode(shortCode);
    try {
      const result = await deleteAdminUrl(authorizedRequest, shortCode);
      setUrlActionMessage(result.message);
      if (urlsPage && urlsPage.content.length === 1 && urlPageNum > 0) {
        setStatsRefreshTick((tick) => tick + 1);
        setUsersRefreshTick((tick) => tick + 1);
        setUrlPageNum(urlPageNum - 1);
      } else {
        triggerRefresh();
      }
    } catch (error) {
      setUrlActionError(getErrorMessage(error, `Failed to delete short URL '${shortCode}'.`));
    } finally {
      setDeletingShortCode(null);
    }
  }

  function handleUserSearchSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setUserPageNum(0);
    setAppliedUserSearch(userSearchDraft.trim());
  }

  function handleClearUserSearch() {
    setUserSearchDraft('');
    setAppliedUserSearch('');
    setUserPageNum(0);
  }

  async function handleRoleChange(targetUser: UserSummaryResponse, nextRole: Role) {
    if (targetUser.role === nextRole) {
      return;
    }
    setUserActionError(null);
    setUserActionMessage(null);
    setUpdatingUserId(targetUser.id);
    try {
      const updated = await updateAdminUserRole(authorizedRequest, targetUser.id, nextRole);
      setUserActionMessage(`Updated ${updated.email} role to ${updated.role}.`);
      triggerRefresh();
    } catch (error) {
      setUserActionError(getErrorMessage(error, `Failed to update role for ${targetUser.email}.`));
    } finally {
      setUpdatingUserId(null);
    }
  }

  async function handleDeleteUser(targetUser: UserSummaryResponse) {
    setUserActionError(null);
    setUserActionMessage(null);
    setDeletingUserId(targetUser.id);
    try {
      const result = await deleteAdminUser(authorizedRequest, targetUser.id);
      setUserActionMessage(result.message);
      if (usersPage && usersPage.content.length === 1 && userPageNum > 0) {
        setStatsRefreshTick((tick) => tick + 1);
        setUrlsRefreshTick((tick) => tick + 1);
        setUserPageNum(userPageNum - 1);
      } else {
        triggerRefresh();
      }
    } catch (error) {
      setUserActionError(getErrorMessage(error, `Failed to delete user ${targetUser.email}.`));
    } finally {
      setDeletingUserId(null);
    }
  }

  function handleInspectUserLinks(userId: number) {
    setUserIdDraft(String(userId));
    setAppliedUserId(userId);
    setUrlPageNum(0);
    setActiveTab('urls');
  }

  function handleTabKeyDown(event: KeyboardEvent<HTMLButtonElement>, currentTab: AdminTab) {
    const idx = ADMIN_TABS.indexOf(currentTab);
    let nextTab: AdminTab | null = null;
    if (event.key === 'ArrowRight') {
      nextTab = ADMIN_TABS[(idx + 1) % ADMIN_TABS.length];
    } else if (event.key === 'ArrowLeft') {
      nextTab = ADMIN_TABS[(idx - 1 + ADMIN_TABS.length) % ADMIN_TABS.length];
    } else if (event.key === 'Home') {
      nextTab = ADMIN_TABS[0];
    } else if (event.key === 'End') {
      nextTab = ADMIN_TABS[ADMIN_TABS.length - 1];
    }
    if (nextTab) {
      event.preventDefault();
      setActiveTab(nextTab);
      tabRefs.current[nextTab]?.focus();
    }
  }

  return (
    <AppShell
      title="Admin Console"
      subtitle="View system link counts, remove URLs, and manage user accounts."
    >
      <section aria-labelledby="admin-metrics-heading" className="panel-section">
        <div className="section-header">
          <h2 id="admin-metrics-heading">System overview</h2>
          <button
            type="button"
            className="btn-secondary btn-sm"
            onClick={triggerRefresh}
            disabled={statsLoading || urlsLoading || usersLoading}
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
            Loading system statistics...
          </div>
        ) : (
          <div className="metrics-grid metrics-grid-admin">
            <article className="metric-card">
              <span className="metric-label">Total users</span>
              <strong className="metric-value">{formatNumber(stats?.totalUsers)}</strong>
              <span className="metric-subtext">
                {formatNumber(stats?.clientUsers)} clients, {formatNumber(stats?.adminUsers)} admins
              </span>
            </article>
            <article className="metric-card">
              <span className="metric-label">Total links</span>
              <strong className="metric-value">{formatNumber(stats?.totalLinks)}</strong>
              <span className="metric-subtext">
                {formatNumber(stats?.userLinks)} user, {formatNumber(stats?.anonymousLinks)} anonymous
              </span>
            </article>
            <article className="metric-card">
              <span className="metric-label">Active links</span>
              <strong className="metric-value">{formatNumber(stats?.activeLinks)}</strong>
              <span className="metric-subtext">
                {formatNumber(stats?.expiredLinks)} expired links
              </span>
            </article>
            <article className="metric-card">
              <span className="metric-label">Total clicks</span>
              <strong className="metric-value">{formatNumber(stats?.totalClicks)}</strong>
              <span className="metric-subtext">Across all shortened URLs</span>
            </article>
          </div>
        )}
      </section>

      <div className="tabs-bar" role="tablist" aria-label="Admin sections">
        <button
          ref={(el) => {
            tabRefs.current.urls = el;
          }}
          type="button"
          role="tab"
          id="tab-admin-urls"
          aria-selected={activeTab === 'urls'}
          aria-controls="panel-admin-urls"
          tabIndex={activeTab === 'urls' ? 0 : -1}
          className={activeTab === 'urls' ? 'tab-btn tab-btn-active' : 'tab-btn'}
          onClick={() => setActiveTab('urls')}
          onKeyDown={(e) => handleTabKeyDown(e, 'urls')}
        >
          All URLs
        </button>
        <button
          ref={(el) => {
            tabRefs.current.users = el;
          }}
          type="button"
          role="tab"
          id="tab-admin-users"
          aria-selected={activeTab === 'users'}
          aria-controls="panel-admin-users"
          tabIndex={activeTab === 'users' ? 0 : -1}
          className={activeTab === 'users' ? 'tab-btn tab-btn-active' : 'tab-btn'}
          onClick={() => setActiveTab('users')}
          onKeyDown={(e) => handleTabKeyDown(e, 'users')}
        >
          Users
        </button>
        <button
          ref={(el) => {
            tabRefs.current.highlights = el;
          }}
          type="button"
          role="tab"
          id="tab-admin-highlights"
          aria-selected={activeTab === 'highlights'}
          aria-controls="panel-admin-highlights"
          tabIndex={activeTab === 'highlights' ? 0 : -1}
          className={activeTab === 'highlights' ? 'tab-btn tab-btn-active' : 'tab-btn'}
          onClick={() => setActiveTab('highlights')}
          onKeyDown={(e) => handleTabKeyDown(e, 'highlights')}
        >
          System highlights
        </button>
      </div>

      {activeTab === 'urls' && (
        <section
          role="tabpanel"
          id="panel-admin-urls"
          aria-labelledby="tab-admin-urls"
          className="workbench-card card-focal"
        >
          <div className="section-header">
            <div>
              <h2>All shortened URLs</h2>
              <p className="section-description">
                Filter by owner user ID or search across short codes and destination URLs. Click counts sync periodically after redirects.
              </p>
            </div>
          </div>

          <div className="toolbar-row">
            <form onSubmit={handleUrlFilterSubmit} className="search-form" role="search">
              <label htmlFor="admin-url-search" className="sr-only">
                Search all URLs
              </label>
              <input
                id="admin-url-search"
                type="search"
                placeholder="Search code or destination URL"
                value={urlSearchDraft}
                onChange={(e) => setUrlSearchDraft(e.target.value)}
              />
              <label htmlFor="admin-url-userid" className="sr-only">
                Filter by user ID
              </label>
              <input
                id="admin-url-userid"
                type="text"
                inputMode="numeric"
                className="input-narrow"
                placeholder="User ID"
                value={userIdDraft}
                onChange={(e) => setUserIdDraft(e.target.value)}
              />
              <button type="submit" className="btn-secondary btn-sm">
                Apply
              </button>
              {(appliedUrlSearch || appliedUserId !== undefined || urlSearchDraft || userIdDraft) && (
                <button
                  type="button"
                  className="btn-secondary btn-sm"
                  onClick={handleClearUrlFilters}
                >
                  Clear
                </button>
              )}
            </form>

            <label className="inline-select">
              <span>Sort</span>
              <select
                value={urlSort}
                onChange={(e) => {
                  setUrlSort(e.target.value);
                  setUrlPageNum(0);
                }}
                aria-label="Sort all URLs"
              >
                <option value="createdAt,desc">Newest first</option>
                <option value="createdAt,asc">Oldest first</option>
                <option value="clickCount,desc">Most clicks</option>
                <option value="expiresAt,asc">Expiring soon</option>
                <option value="shortCode,asc">Code A to Z</option>
                <option value="id,desc">Highest ID</option>
              </select>
            </label>
          </div>

          {appliedUserId !== undefined && (
            <div className="filter-banner">
              <span>Showing URLs owned by user ID #{appliedUserId}</span>
              <button
                type="button"
                className="btn-secondary btn-xs"
                onClick={() => {
                  setUserIdDraft('');
                  setAppliedUserId(undefined);
                  setUrlPageNum(0);
                }}
              >
                Remove user filter
              </button>
            </div>
          )}

          {urlActionMessage && (
            <div className="alert-success" role="status">
              {urlActionMessage}
            </div>
          )}
          {urlActionError && (
            <div className="alert-error" role="alert">
              {urlActionError}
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
              Loading system URLs...
            </div>
          ) : !urlsPage || urlsPage.content.length === 0 ? (
            <div className="state-box state-box-row">
              <span>
                {appliedUrlSearch || appliedUserId !== undefined
                  ? 'No URLs matched the current filter.'
                  : 'No shortened URLs exist in the system yet.'}
              </span>
              {(appliedUrlSearch || appliedUserId !== undefined) && (
                <button
                  type="button"
                  className="btn-secondary btn-sm"
                  onClick={handleClearUrlFilters}
                >
                  Clear filters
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
                      <th>Owner</th>
                      <th>Clicks</th>
                      <th>Status</th>
                      <th>Created</th>
                      <th>Actions</th>
                    </tr>
                  </thead>
                  <tbody>
                    {urlsPage.content.map((item) => {
                      const safeHref = toSafeHttpUrl(item.originalUrl);
                      return (
                        <tr key={item.id}>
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
                          <td data-label="Owner">
                            {item.userEmail ? (
                              <span className="owner-cell">
                                {item.userEmail}{' '}
                                <span className="muted-inline">(#{item.userId})</span>
                              </span>
                            ) : (
                              <span className="muted-inline">Anonymous</span>
                            )}
                          </td>
                          <td data-label="Clicks">{formatNumber(item.clickCount)}</td>
                          <td data-label="Status">
                            <span
                              className={
                                item.isExpired ? 'status-pill status-expired' : 'status-pill status-active'
                              }
                            >
                              {item.isExpired ? 'Expired' : 'Active'}
                            </span>
                          </td>
                          <td data-label="Created">{formatDateTime(item.createdAt)}</td>
                          <td data-label="Actions">
                            <ConfirmDeleteButton
                              itemName={item.shortCode}
                              isDeleting={deletingShortCode === item.shortCode}
                              onConfirm={() => handleDeleteAdminUrl(item.shortCode)}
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
                size={urlPageSize}
                disabled={urlsLoading}
                onPageChange={setUrlPageNum}
                onSizeChange={(nextSize) => {
                  setUrlPageSize(nextSize);
                  setUrlPageNum(0);
                }}
              />
            </>
          )}
        </section>
      )}

      {activeTab === 'users' && (
        <section
          role="tabpanel"
          id="panel-admin-users"
          aria-labelledby="tab-admin-users"
          className="workbench-card card-focal"
        >
          <div className="section-header">
            <div>
              <h2>User accounts</h2>
              <p className="section-description">
                Search users, promote or demote roles, inspect a user&apos;s links, or remove accounts.
              </p>
            </div>
          </div>

          <div className="toolbar-row">
            <form onSubmit={handleUserSearchSubmit} className="search-form" role="search">
              <label htmlFor="admin-user-search" className="sr-only">
                Search users by email
              </label>
              <input
                id="admin-user-search"
                type="search"
                placeholder="Search by user email"
                value={userSearchDraft}
                onChange={(e) => setUserSearchDraft(e.target.value)}
              />
              <button type="submit" className="btn-secondary btn-sm">
                Search
              </button>
              {(appliedUserSearch || userSearchDraft) && (
                <button
                  type="button"
                  className="btn-secondary btn-sm"
                  onClick={handleClearUserSearch}
                >
                  Clear
                </button>
              )}
            </form>

            <label className="inline-select">
              <span>Sort</span>
              <select
                value={userSort}
                onChange={(e) => {
                  setUserSort(e.target.value);
                  setUserPageNum(0);
                }}
                aria-label="Sort users"
              >
                <option value="createdAt,desc">Newest joined</option>
                <option value="email,asc">Email A to Z</option>
                <option value="role,asc">Role</option>
                <option value="id,asc">Lowest ID</option>
              </select>
            </label>
          </div>

          {userActionMessage && (
            <div className="alert-success" role="status">
              {userActionMessage}
            </div>
          )}
          {userActionError && (
            <div className="alert-error" role="alert">
              {userActionError}
            </div>
          )}

          {usersError ? (
            <div className="alert-error alert-with-action" role="alert">
              <span>{usersError}</span>
              <button type="button" className="btn-secondary btn-sm" onClick={triggerRefresh}>
                Retry
              </button>
            </div>
          ) : usersLoading && !usersPage ? (
            <div className="state-box" role="status" aria-live="polite">
              Loading user accounts...
            </div>
          ) : !usersPage || usersPage.content.length === 0 ? (
            <div className="state-box state-box-row">
              <span>
                {appliedUserSearch
                  ? `No user accounts matched "${appliedUserSearch}".`
                  : 'No user accounts exist yet.'}
              </span>
              {appliedUserSearch && (
                <button
                  type="button"
                  className="btn-secondary btn-sm"
                  onClick={handleClearUserSearch}
                >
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
                      <th>ID</th>
                      <th>Email</th>
                      <th>Role</th>
                      <th>Links</th>
                      <th>Clicks</th>
                      <th>Joined</th>
                      <th>Actions</th>
                    </tr>
                  </thead>
                  <tbody>
                    {usersPage.content.map((account) => {
                      const isSelf =
                        currentUser?.email.toLowerCase() === account.email.toLowerCase();
                      const isBusy =
                        updatingUserId === account.id || deletingUserId === account.id;
                      return (
                        <tr key={account.id}>
                          <td data-label="ID">#{account.id}</td>
                          <td data-label="Email">
                            <span>{account.email}</span>
                            {isSelf && <span className="self-marker"> (You)</span>}
                          </td>
                          <td data-label="Role">
                            <select
                              aria-label={`Role for ${account.email}`}
                              value={account.role}
                              disabled={isSelf || isBusy}
                              onChange={(e) => {
                                void handleRoleChange(account, e.target.value as Role);
                              }}
                            >
                              <option value="CLIENT">CLIENT</option>
                              <option value="ADMIN">ADMIN</option>
                            </select>
                          </td>
                          <td data-label="Links">{formatNumber(account.totalLinks)}</td>
                          <td data-label="Clicks">{formatNumber(account.totalClicks)}</td>
                          <td data-label="Joined">{formatDateTime(account.createdAt)}</td>
                          <td data-label="Actions">
                            <div className="inline-actions">
                              <button
                                type="button"
                                className="btn-secondary btn-sm"
                                onClick={() => handleInspectUserLinks(account.id)}
                              >
                                View links
                              </button>
                              <ConfirmDeleteButton
                                itemName={account.email}
                                disabled={isSelf || isBusy}
                                isDeleting={deletingUserId === account.id}
                                onConfirm={() => handleDeleteUser(account)}
                              />
                            </div>
                          </td>
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
              </div>

              <PaginationControls
                page={usersPage.page}
                totalPages={usersPage.totalPages}
                totalElements={usersPage.totalElements}
                hasPrevious={usersPage.hasPrevious}
                hasNext={usersPage.hasNext}
                size={userPageSize}
                disabled={usersLoading}
                onPageChange={setUserPageNum}
                onSizeChange={(nextSize) => {
                  setUserPageSize(nextSize);
                  setUserPageNum(0);
                }}
              />
            </>
          )}
        </section>
      )}

      {activeTab === 'highlights' && (
        <section
          role="tabpanel"
          id="panel-admin-highlights"
          aria-labelledby="tab-admin-highlights"
          className="highlights-grid"
        >
          <article className="workbench-card">
            <h2>Top links system-wide</h2>
            {!stats || stats.topLinks.length === 0 ? (
              <p className="empty-inline">No links exist yet.</p>
            ) : (
              <ul className="compact-list">
                {stats.topLinks.map((link) => (
                  <li key={link.id} className="compact-list-item">
                    <div className="compact-item-main">
                      <span className="mono-code">{link.shortCode}</span>
                      <span className="url-truncate" title={link.originalUrl}>
                        {link.originalUrl}
                      </span>
                      <span className="muted-inline">
                        {link.userEmail ? link.userEmail : 'Anonymous'}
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
            <h2>Recent users</h2>
            {!stats || stats.recentUsers.length === 0 ? (
              <p className="empty-inline">No registered users yet.</p>
            ) : (
              <ul className="compact-list">
                {stats.recentUsers.map((account) => (
                  <li key={account.id} className="compact-list-item">
                    <div className="compact-item-main">
                      <span>{account.email}</span>
                      <span className="muted-inline">
                        {account.role} • {formatNumber(account.totalLinks)} links
                      </span>
                    </div>
                    <div className="compact-item-meta">
                      <span className="muted-inline">{formatDateTime(account.createdAt)}</span>
                    </div>
                  </li>
                ))}
              </ul>
            )}
          </article>
        </section>
      )}
    </AppShell>
  );
}
