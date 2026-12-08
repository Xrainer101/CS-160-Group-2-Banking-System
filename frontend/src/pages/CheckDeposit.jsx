import { useEffect, useState } from "react";
import {
  Camera,
  CheckCircle2,
  Clock3,
  UploadCloud,
} from "lucide-react";

import { money } from "../data/mockData";

import {
  getCheckDeposits,
  submitCheckDeposit,
} from "../api/checkDepositApi";

const MAX_IMAGE_SIZE = 5 * 1024 * 1024;
const MAX_SOURCE_SIZE = 20 * 1024 * 1024;
const MAX_PIXELS = 20_000_000;

const ALLOWED_EXTENSIONS =
  /\.(jpg|jpeg|png|webp|heic|heif)$/i;

function validateSelectedFile(file) {
  if (!file) {
    throw new Error("Please select an image.");
  }

  if (!ALLOWED_EXTENSIONS.test(file.name)) {
    throw new Error(
      "Unsupported image format. Select JPEG, PNG, " +
        "WebP, HEIC, or HEIF."
    );
  }

  if (file.size === 0) {
    throw new Error("The selected image is empty.");
  }

  if (file.size > MAX_SOURCE_SIZE) {
    throw new Error(
      "The selected image must be under 20 MB."
    );
  }
}

async function decodeImage(file) {
  const objectUrl = URL.createObjectURL(file);

  try {
    const image = new Image();

    await new Promise((resolve, reject) => {
      image.onload = resolve;

      image.onerror = () => {
        reject(
          new Error(
            "Unable to read this image format. " +
              "If this is an iPhone HEIC photo, " +
              "convert it to JPEG or PNG and try again."
          )
        );
      };

      image.src = objectUrl;
    });

    return image;
  } finally {
    URL.revokeObjectURL(objectUrl);
  }
}

function createJpegBlob(canvas, quality) {
  return new Promise((resolve, reject) => {
    canvas.toBlob(
      (blob) => {
        if (!blob) {
          reject(
            new Error("Could not convert the image.")
          );
          return;
        }

        resolve(blob);
      },
      "image/jpeg",
      quality
    );
  });
}

async function prepareImage(file) {
  validateSelectedFile(file);

  const image = await decodeImage(file);

  const width = image.naturalWidth;
  const height = image.naturalHeight;

  if (width < 400 || height < 250) {
    throw new Error(
      "Image resolution is too low. " +
        "The minimum is 400 × 250 pixels."
    );
  }

  if (width * height > MAX_PIXELS) {
    throw new Error(
      "Image resolution is too large. " +
        "Use a smaller image."
    );
  }

  const extension = file.name
    .split(".")
    .pop()
    .toLowerCase();

  // JPEG and PNG are already supported by the backend.
  if (
    ["jpg", "jpeg", "png"].includes(extension) &&
    ["image/jpeg", "image/png"].includes(file.type)
  ) {
    if (file.size > MAX_IMAGE_SIZE) {
      throw new Error(
        "JPEG and PNG images must be under 5 MB."
      );
    }

    return file;
  }

  // Convert browser-readable formats such as WebP
  // to JPEG before sending them to the existing API.
  const canvas = document.createElement("canvas");

  canvas.width = width;
  canvas.height = height;

  const context = canvas.getContext("2d");

  if (!context) {
    throw new Error(
      "Image conversion is unavailable in this browser."
    );
  }

  context.fillStyle = "#ffffff";
  context.fillRect(0, 0, width, height);
  context.drawImage(image, 0, 0);

  let jpegBlob = null;

  for (const quality of [0.9, 0.8, 0.7, 0.6]) {
    jpegBlob = await createJpegBlob(canvas, quality);

    if (jpegBlob.size <= MAX_IMAGE_SIZE) {
      break;
    }
  }

  if (!jpegBlob || jpegBlob.size > MAX_IMAGE_SIZE) {
    throw new Error(
      "The converted image exceeds 5 MB. " +
        "Use a smaller image."
    );
  }

  const fileName = file.name.replace(/\.[^.]+$/, "");

  return new File(
    [jpegBlob],
    `${fileName}.jpg`,
    { type: "image/jpeg" }
  );
}

function PhotoInput({
  title,
  file,
  onChange,
  onError,
  disabled,
  resetKey,
}) {
  const [preview, setPreview] = useState("");
  const [previewUnavailable, setPreviewUnavailable] =
    useState(false);

  useEffect(() => {
    setPreviewUnavailable(false);

    if (!file) {
      setPreview("");
      return;
    }

    const url = URL.createObjectURL(file);
    setPreview(url);

    return () => URL.revokeObjectURL(url);
  }, [file]);

  function handleChange(event) {
    const selected = event.target.files?.[0] || null;

    onError("");

    if (!selected) {
      onChange(null);
      return;
    }

    try {
      validateSelectedFile(selected);
      onChange(selected);
    } catch (error) {
      onChange(null);
      onError(`${title}: ${error.message}`);
      event.target.value = "";
    }
  }

  return (
    <div
      style={{
        border: "1px dashed #b7c7e2",
        borderRadius: 14,
        padding: 18,
        background: "#f9fbff",
      }}
    >
      <h3
        style={{
          display: "flex",
          gap: 8,
          alignItems: "center",
        }}
      >
        <Camera size={20} />
        {title}
      </h3>

      <p style={{ color: "#667a98" }}>
        Use a fictional check on a flat, well-lit
        surface. Capture all four corners.
      </p>

      <input
        key={resetKey}
        type="file"
        accept="image/jpeg,image/png,image/webp,.heic,.heif"
        capture="environment"
        aria-label={title}
        disabled={disabled}
        onChange={handleChange}
      />

      {preview && !previewUnavailable && (
        <img
          src={preview}
          alt={`${title} preview`}
          onError={() => setPreviewUnavailable(true)}
          style={{
            display: "block",
            marginTop: 14,
            width: "100%",
            maxHeight: 260,
            objectFit: "contain",
            borderRadius: 10,
          }}
        />
      )}

      {file && (
        <small
          style={{
            display: "block",
            marginTop: 8,
            color: "#667a98",
          }}
        >
          Selected: {file.name} —{" "}
          {(file.size / 1024 / 1024).toFixed(2)} MB
        </small>
      )}

      {previewUnavailable && (
        <small style={{ color: "#9a6700" }}>
          Preview unavailable. This browser may not
          support this image format.
        </small>
      )}
    </div>
  );
}

export default function CheckDeposit({
  accounts = [],
}) {
  const activeAccounts = accounts.filter(
    (account) => account.status === "active"
  );

  const [accountId, setAccountId] = useState("");
  const [amount, setAmount] = useState("");
  const [front, setFront] = useState(null);
  const [back, setBack] = useState(null);
  const [resetKey, setResetKey] = useState(0);

  const [submitting, setSubmitting] = useState(false);
  const [loadingHistory, setLoadingHistory] =
    useState(false);

  const [history, setHistory] = useState([]);
  const [error, setError] = useState("");
  const [success, setSuccess] = useState("");

  const selectedAccount =
    activeAccounts.find(
      (account) =>
        String(account.id) === String(accountId)
    ) || activeAccounts[0];

  async function refreshHistory() {
    setLoadingHistory(true);

    try {
      const result = await getCheckDeposits();
      setHistory(result.deposits || []);
    } catch (failure) {
      setError(
        failure.message ||
          "Unable to load check deposit history."
      );
    } finally {
      setLoadingHistory(false);
    }
  }

  useEffect(() => {
    let alive = true;

    getCheckDeposits()
      .then((result) => {
        if (alive) {
          setHistory(result.deposits || []);
        }
      })
      .catch(() => {
        // Submission remains available even when
        // the history request cannot be completed.
      });

    return () => {
      alive = false;
    };
  }, []);

  async function submit(event) {
    event.preventDefault();

    setError("");
    setSuccess("");

    if (submitting) return;

    const value = amount.trim();

    if (!selectedAccount) {
      setError("Please select an active bank account.");
      return;
    }

    if (!/^\d+(\.\d{1,2})?$/.test(value)) {
      setError(
        "Enter a valid amount such as 50 or 50.25."
      );
      return;
    }

    if (
      Number(value) <= 0 ||
      Number(value) > 10000
    ) {
      setError(
        "The amount must be between $0.01 and $10,000."
      );
      return;
    }

    if (!front) {
      setError(
        "Please upload the front image of the check."
      );
      return;
    }

    if (!back) {
      setError(
        "Please upload the back image of the check."
      );
      return;
    }

    setSubmitting(true);

    try {
      const [frontImage, backImage] =
        await Promise.all([
          prepareImage(front),
          prepareImage(back),
        ]);

      const result = await submitCheckDeposit({
        accountId: selectedAccount.id,
        amount: value,
        front: frontImage,
        back: backImage,
      });

      setSuccess(
        `Demo check submission #${result.deposit.id} ` +
          "recorded as pending. Your account balance " +
          "has not changed."
      );

      setAmount("");
      setFront(null);
      setBack(null);
      setResetKey((current) => current + 1);

      await refreshHistory();
    } catch (failure) {
      setError(
        failure.message ||
          "Could not submit the check."
      );
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <>
      <div className="page-heading">
        <span className="eyebrow">
          MOBILE BANKING
        </span>

        <h1>Mobile Check Deposit</h1>

        <p>
          Photograph both sides of a fictional check
          and submit a simulated deposit request.
        </p>
      </div>

      <section className="panel">
        <div
          style={{
            display: "flex",
            alignItems: "center",
            gap: 10,
            marginBottom: 20,
          }}
        >
          <UploadCloud
            size={26}
            color="#2855c8"
          />

          <div>
            <h2 style={{ margin: 0 }}>
              Submit a check
            </h2>

            <small>
              Academic demonstration — no real funds
              are deposited.
            </small>
          </div>
        </div>

        <form
          className="stacked-form"
          onSubmit={submit}
          noValidate
        >
          <label>
            Deposit into account

            <select
              value={selectedAccount?.id ?? ""}
              onChange={(e) =>
                setAccountId(e.target.value)
              }
              disabled={
                submitting || !activeAccounts.length
              }
            >
              {!activeAccounts.length && (
                <option value="">
                  No active accounts available
                </option>
              )}

              {activeAccounts.map((account) => (
                <option
                  key={account.id}
                  value={account.id}
                >
                  {account.type} {account.number}
                </option>
              ))}
            </select>
          </label>

          {selectedAccount && (
            <p style={{ color: "#667a98" }}>
              Current available balance:{" "}
              <strong>
                {money(selectedAccount.available)}
              </strong>
            </p>
          )}

          <label>
            Check amount (USD)

            <input
              type="text"
              inputMode="decimal"
              placeholder="0.00"
              value={amount}
              disabled={submitting}
              onChange={(e) =>
                setAmount(e.target.value)
              }
            />
          </label>

          <div
            style={{
              display: "grid",
              gridTemplateColumns:
                "repeat(auto-fit, minmax(250px, 1fr))",
              gap: 18,
              marginTop: 12,
            }}
          >
            <PhotoInput
              title="Front of check"
              file={front}
              onChange={setFront}
              onError={setError}
              disabled={submitting}
              resetKey={resetKey}
            />

            <PhotoInput
              title="Back of check"
              file={back}
              onChange={setBack}
              onError={setError}
              disabled={submitting}
              resetKey={resetKey}
            />
          </div>

          <p
            style={{
              color: "#667a98",
              fontSize: 13,
            }}
          >
            Supported: JPEG, PNG, and WebP. HEIC/HEIF
            conversion depends on browser compatibility.
            Images must meet the backend's size and
            resolution requirements.
          </p>

          <div
            style={{
              padding: 16,
              borderRadius: 12,
              background: "#fff6e4",
              marginTop: 12,
              fontSize: 14,
            }}
          >
            <strong>
              For demonstration only
            </strong>

            <p style={{ margin: "6px 0 0" }}>
              Use a fictional/sample check, not a real
              financial document. Photos are inspected
              and discarded by the backend. This
              feature does not verify or settle checks
              and will not increase your account balance.
            </p>
          </div>

          {error && (
            <p
              role="alert"
              className="form-error"
            >
              {error}
            </p>
          )}

          {success && (
            <p
              role="status"
              style={{
                color: "#16865c",
                display: "flex",
                alignItems: "center",
                gap: 8,
              }}
            >
              <CheckCircle2 size={20} />
              {success}
            </p>
          )}

          <button
            className="button button-primary"
            type="submit"
            disabled={
              submitting || !selectedAccount
            }
          >
            <Camera size={18} />

            {submitting
              ? "Validating and submitting..."
              : "Submit demo check"}
          </button>
        </form>
      </section>

      <section className="panel">
        <div
          style={{
            display: "flex",
            justifyContent: "space-between",
            gap: 12,
          }}
        >
          <h2>Check submission history</h2>

          <button
            type="button"
            className="button button-outline"
            onClick={refreshHistory}
            disabled={loadingHistory}
          >
            {loadingHistory
              ? "Refreshing..."
              : "Refresh"}
          </button>
        </div>

        {!history.length && (
          <p className="empty">
            No check submissions yet.
          </p>
        )}

        <div className="summary-list">
          {history.map((item) => (
            <div
              className="summary-row"
              key={item.id}
            >
              <span>
                <strong>
                  <Clock3
                    size={16}
                    style={{
                      display: "inline",
                      marginRight: 5,
                    }}
                  />
                  {item.status || "Pending review"}
                </strong>

                <small
                  style={{
                    display: "block",
                    marginTop: 5,
                  }}
                >
                  Account #{item.account_id} ·{" "}
                  {new Date(
                    item.created_at
                  ).toLocaleString()}
                </small>
              </span>

              <strong>
                {money(item.amount)}
              </strong>
            </div>
          ))}
        </div>
      </section>
    </>
  );
}
