import { useEffect, useState } from 'react';
import { QRCodeSVG } from 'qrcode.react';
import { donationWallets, links } from '../content.js';
import { ArrowIcon, CopyIcon } from './Icons.jsx';

function Wallet({ wallet: { asset, network, address } }) {
  const [feedback, setFeedback] = useState('');

  useEffect(() => {
    if (feedback !== 'copied') return;
    const timer = window.setTimeout(() => setFeedback(''), 3500);
    return () => window.clearTimeout(timer);
  }, [feedback]);

  async function copyAddress() {
    try {
      await navigator.clipboard.writeText(address);
      setFeedback('copied');
    } catch {
      setFeedback('manual');
    }
  }

  return (
    <div className="wallet">
      <QRCodeSVG
        value={address}
        size={164}
        level="M"
        marginSize={4}
        aria-label={`${asset} address on ${network}`}
      />
      <div className="wallet__details">
        <p className="wallet__network" aria-live="polite">{asset} on {network}</p>
        <code dir="ltr">{address}</code>
        <button type="button" className="btn btn--ghost" onClick={copyAddress}>
          <CopyIcon />
          {feedback === 'copied' ? 'Copied!' : `Copy ${asset} address`}
        </button>
        <p role="status" className={feedback === 'manual' ? 'wallet__notice' : 'visually-hidden'}>
          {feedback === 'copied' && `${asset} address copied.`}
          {feedback === 'manual' && 'Select the address above to copy it manually.'}
        </p>
      </div>
    </div>
  );
}

export default function Donations() {
  const [wallet, setWallet] = useState(donationWallets[0]);

  return (
    <section className="section donations" id="donate" aria-labelledby="donate-heading">
      <div>
        <p className="section__num">04 / Donations</p>
        <h2 className="section__title" id="donate-heading">Support PGRazor</h2>
        <p className="section__lead">
          PGRazor is free and open source. If you’d like to support development, you can
          donate through Ko-fi or send crypto.
        </p>
        <a className="btn btn--primary" href={links.kofi}>
          Support on Ko-fi <ArrowIcon />
        </a>
      </div>

      <div className="donations__crypto">
        <h3 id="crypto-heading">Donate with crypto</h3>
        <div className="donations__assets" role="radiogroup" aria-labelledby="crypto-heading">
          {donationWallets.map((option) => (
            <label key={option.asset}>
              <input
                className="visually-hidden"
                type="radio"
                name="donation-asset"
                value={option.asset}
                checked={wallet === option}
                onChange={() => setWallet(option)}
              />
              <span>{option.asset}</span>
            </label>
          ))}
        </div>
        <Wallet key={wallet.asset} wallet={wallet} />
        <p className="donations__note">
          Check the network before sending. USDC and ETH use different addresses.
        </p>
      </div>
    </section>
  );
}
