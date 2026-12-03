import { PasskeySignInForm } from "@/components/auth/PasskeySignInForm";
import styles from "./sign-in-page.module.css";

type SignInPageProps = {
  searchParams: Promise<{ expired?: string }>;
};

export default async function SignInPage({ searchParams }: SignInPageProps) {
  const params = await searchParams;
  const expired = params.expired === "1";
  return (
    <main className={styles.page}>
      <PasskeySignInForm expired={expired} />
    </main>
  );
}