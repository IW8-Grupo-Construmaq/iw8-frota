-- A função interna normalizar_itinerario não precisa ser chamada de fora.
revoke execute on function public.normalizar_itinerario(jsonb) from authenticated;
