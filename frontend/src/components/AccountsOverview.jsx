import { Link, useLocation } from "react-router-dom";
import AccountCard from "./AccountCard";

export default function AccountsOverview({
  accounts = [],
}) {
  const { pathname } = useLocation();

  const isAccountsPage = pathname === "/accounts";

  return (
    <section className="section">
      <div className="section-heading">
        <div>
          <span className="eyebrow">YOUR MONEY</span>
          <h2>Your accounts</h2>
        </div>

        {!isAccountsPage && (
          <Link className="text-link" to="/accounts">
            View details →
          </Link>
        )}
      </div>

      <div className="accounts-grid">
        {!accounts.length ? (
          <p className="empty">No accounts found.</p>
        ) : (
          accounts.map((account) => (
            <AccountCard
              key={account.id}
              account={account}
            />
          ))
        )}
      </div>
    </section>
  );
}
