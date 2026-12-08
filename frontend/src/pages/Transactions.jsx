import { useMemo, useState } from "react";
import { Search } from "lucide-react";
import { TransactionRows } from "../components/RecentTransactions";

function getAccountLabel(account) {
  const type = account.type || account.account_type || "Account";

  // Prefer the existing masked display number.
  const number = account.number || account.account_number;

  if (number) {
    const digits = String(number).replace(/\D/g, "");
    const lastFour = digits.slice(-4);

    if (lastFour) {
      return `${type} — •••• ${lastFour}`;
    }
  }

  return `${type} — Account ID ${account.id}`;
}

export default function Transactions({
  transactions = [],
  accounts = [],
}) {
  const [search, setSearch] = useState("");
  const [filter, setFilter] = useState("all");
  const [account, setAccount] = useState("all");

  const results = useMemo(() => {
    const query = search.trim().toLowerCase();

    return transactions.filter((transaction) => {
      const searchableText = [
        transaction.name,
        transaction.category,
      ]
        .filter(Boolean)
        .join(" ")
        .toLowerCase();

      const matchesSearch = searchableText.includes(query);

      const isCompleted =
        !transaction.status ||
        transaction.status === "completed";

      const matchesType =
        filter === "all" ||
        (isCompleted &&
          (filter === "income"
            ? transaction.amount > 0
            : transaction.amount < 0));

      const transactionAccount =
        transaction.account_id ?? transaction.account;

      const matchesAccount =
        account === "all" ||
        String(transactionAccount) === account;

      return matchesSearch && matchesType && matchesAccount;
    });
  }, [transactions, search, filter, account]);

  return (
    <>
      <div className="page-heading">
        <span className="eyebrow">ACTIVITY</span>
        <h1>Transactions</h1>
        <p>Search and filter your transaction history.</p>
      </div>

      <section className="panel">
        <div className="filter-bar">
          <label className="search-box">
            <Search size={18} />
            <input
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="Search transactions"
              aria-label="Search transactions"
            />
          </label>

          <select
            value={filter}
            onChange={(e) => setFilter(e.target.value)}
            aria-label="Transaction type"
          >
            <option value="all">All activity</option>
            <option value="income">Money in</option>
            <option value="expense">Money out</option>
          </select>

          <select
            value={account}
            onChange={(e) => setAccount(e.target.value)}
            aria-label="Account"
          >
            <option value="all">All accounts</option>

            {accounts.map((a) => (
              <option key={a.id} value={String(a.id)}>
                {getAccountLabel(a)}
              </option>
            ))}
          </select>
        </div>

        <TransactionRows transactions={results} />
      </section>
    </>
  );
}
