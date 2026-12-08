import { useEffect, useState } from "react";
import {
  deleteOwnProfile,
  updateProfileName,
} from "../api/bankingApi";

function getPreferenceKey(user) {
  const userId =
    user?.userId ??
    user?.id ??
    user?.email ??
    user?.username;

  if (!userId) return null;

  return `banking-notifications:${userId}`;
}

function loadNotificationPreferences(user) {
  const defaults = {
    alerts: true,
    updates: false,
  };

  const key = getPreferenceKey(user);
  if (!key) return defaults;

  try {
    const saved = localStorage.getItem(key);
    if (!saved) return defaults;

    const parsed = JSON.parse(saved);

    return {
      alerts:
        typeof parsed.alerts === "boolean"
          ? parsed.alerts
          : defaults.alerts,
      updates:
        typeof parsed.updates === "boolean"
          ? parsed.updates
          : defaults.updates,
    };
  } catch {
    return defaults;
  }
}

export default function Settings({
  user,
  notify,
  signOut,
  bankingLoading,
  onUserUpdated,
}) {
  const [name, setName] = useState(user.name);

  const [preferences, setPreferences] = useState(() =>
    loadNotificationPreferences(user)
  );

  const [deleting, setDeleting] = useState(false);
  const [saving, setSaving] = useState(false);
  const [preferenceMessage, setPreferenceMessage] =
    useState("");

  const preferenceKey = getPreferenceKey(user);

  useEffect(() => {
    setName(user.name);
  }, [user.name]);

  useEffect(() => {
    setPreferences(loadNotificationPreferences(user));
    setPreferenceMessage("");
  }, [preferenceKey]);

  function updateNotificationPreference(field, value) {
    const updated = {
      ...preferences,
      [field]: value,
    };

    setPreferences(updated);

    if (!preferenceKey) {
      setPreferenceMessage(
        "Preferences cannot be saved without a user ID."
      );
      return;
    }

    try {
      localStorage.setItem(
        preferenceKey,
        JSON.stringify(updated)
      );

      setPreferenceMessage(
        "Notification preferences saved in this browser."
      );
    } catch {
      setPreferenceMessage(
        "Unable to save notification preferences."
      );
    }
  }

  async function handleDeleteProfile() {
    const confirmed = window.confirm(
      "Are you sure you want to DELETE your profile? " +
        "THIS ACTION CANNOT BE UNDONE"
    );

    if (!confirmed) return;

    setDeleting(true);

    try {
      await deleteOwnProfile();

      // Clear preferences only after confirmed deletion.
      if (preferenceKey) {
        localStorage.removeItem(preferenceKey);
      }

      notify("Account deleted successfully.");
      signOut();
    } catch (error) {
      notify(
        error.message || "Unable to delete your profile."
      );
    } finally {
      setDeleting(false);
    }
  }

  async function handleSaveProfile() {
    setSaving(true);

    try {
      const updatedProfile = await updateProfileName(name);

      onUserUpdated(updatedProfile);
      notify("Display name saved successfully.");
    } catch (error) {
      notify(
        error.message || "Unable to save display name."
      );
    } finally {
      setSaving(false);
    }
  }

  if (bankingLoading) {
    return (
      <>
        <div className="page-heading">
          <span className="eyebrow">PREFERENCES</span>
          <h1>Settings</h1>
        </div>

        <div className="two-column">
          <section className="panel">
            <h2>Profile</h2>
            <p className="panel-subtitle">
              Loading your profile...
            </p>
          </section>
        </div>
      </>
    );
  }

  return (
    <>
      <div className="page-heading">
        <span className="eyebrow">PREFERENCES</span>
        <h1>Settings</h1>
      </div>

      <div className="two-column">
        <section className="panel">
          <h2>Profile</h2>

          <form
            className="stacked-form"
            onSubmit={(e) => {
              e.preventDefault();
              handleSaveProfile();
            }}
          >
            <label>
              Display name
              <input
                value={name}
                onChange={(e) => setName(e.target.value)}
              />
            </label>

            <button
              className="button button-primary"
              disabled={saving}
            >
              {saving
                ? "Saving preferences..."
                : "Save preferences"}
            </button>
          </form>
        </section>

        <section className="panel">
          <h2>Delete profile</h2>

          <p className="panel-subtitle">
            Close all bank accounts before deleting your
            profile. This action cannot be undone.
          </p>

          <button
            className="button button-danger"
            type="button"
            onClick={handleDeleteProfile}
            disabled={deleting}
          >
            {deleting
              ? "Deleting profile..."
              : "Delete profile"}
          </button>
        </section>

        <section className="panel">
          <h2>Notifications</h2>

          <label className="toggle-row">
            <span>
              <strong>Transaction alerts</strong>
              <small>Show demo transaction notifications</small>
            </span>

            <input
              type="checkbox"
              checked={preferences.alerts}
              onChange={(e) =>
                updateNotificationPreference(
                  "alerts",
                  e.target.checked
                )
              }
            />
          </label>

          <label className="toggle-row">
            <span>
              <strong>Product updates</strong>
              <small>Show sample product messages</small>
            </span>

            <input
              type="checkbox"
              checked={preferences.updates}
              onChange={(e) =>
                updateNotificationPreference(
                  "updates",
                  e.target.checked
                )
              }
            />
          </label>

          {preferenceMessage && (
            <p className="panel-subtitle" role="status">
              {preferenceMessage}
            </p>
          )}

          <p className="panel-subtitle">
            Notification preferences are saved locally in
            this browser. They are not sent to a server.
          </p>
        </section>
      </div>
    </>
  );
}
