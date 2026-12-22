import { revalidatePath } from "next/cache";

// called after a provider address changes, the cached homes belong to the old address
export async function POST() {
  revalidatePath("/", "layout");
  return Response.json({ ok: true });
}
